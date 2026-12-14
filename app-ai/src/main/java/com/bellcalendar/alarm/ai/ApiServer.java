package com.bellcalendar.alarm.ai;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import com.bellcalendar.alarm.spi.ApiLock;
import com.bellcalendar.alarm.util.AlarmScheduler;
import com.bellcalendar.alarm.util.AlarmStore;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 接口版内置的本地 HTTP 服务（纯 Java Socket 手写，无第三方依赖）。
 *
 * 三重验证，缺一不可：
 *   1. 同一局域网：来源 IP 须为 RFC1918 私有地址（10.x / 172.16~31.x / 192.168.x，不要求与本机同网段，便于交换机互通的不同网段互访），127.0.0.1 也放行（便于本机自测）
 *   2. 密钥：每次开启会话重新生成 16 位随机密钥，头部 X-Api-Key 或 ?key= 传入；连续错 8 次自动关闭
 *   3. 会话有效：用户点「生成连接信息」即授权后台操作，WakeLock 保活防止系统杀后台进程
 *
 * 服务只在用户点「生成连接信息」后启动，点「停止接口」或进程结束即关闭。
 *
 * 另外：任何一次通过上面三重校验的请求都会让界面进入「AI 操作中」锁定态（见 ApiLock），
 * 手机上会盖一层遮罩、不能点也不能改，防止人和 AI 同时写同一份数据；AI 静默 60 秒后自动解锁。
 */
public class ApiServer {

    private static final int BASE_PORT = 8765;
    private static final int PORT_TRIES = 8;
    private static final int MAX_WRONG_KEY = 8;
    private static final int MAX_HEAD = 64 * 1024;
    private static final int MAX_BODY = 128 * 1024;

    /** 每个增删改应答里带上的说明，提示 AI 手机端此刻已锁定 */
    private static final String LOCK_NOTE =
            "手机端界面已锁定（防止与 AI 同时修改冲突）。请把剩余操作连续做完，不要长时间反复轮询；"
                    + "停止请求 60 秒后手机端会自动恢复操作。";

    private static ApiServer INSTANCE;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private int port = BASE_PORT;
    private String key = "";
    private String lanIp = "";
    private int prefixLen = 24;
    private int wrongKey = 0;

    private volatile Runnable onChanged;
    private PowerManager.WakeLock wakeLock;

    private ApiServer(Context c) {
        this.app = c.getApplicationContext();
    }

    public static synchronized ApiServer get(Context c) {
        if (INSTANCE == null) INSTANCE = new ApiServer(c);
        return INSTANCE;
    }

    // ==================== 对外状态 ====================

    public boolean isRunning() { return running; }
    public int getPort() { return port; }
    public String getKey() { return key; }
    public String getLanIp() { return lanIp; }

    /** 数据被接口改动后回调（主线程），让界面列表即时刷新 */
    public void setOnChanged(Runnable r) { onChanged = r; }

    // ==================== 启停 ====================

    /** 开启会话：检测局域网地址、生成新密钥、监听端口。失败返回 null */
    public synchronized String startSession() {
        stopSession();
        String[] lan = detectLan();
        if (lan == null) return null;
        lanIp = lan[0];
        try {
            int p = Integer.parseInt(lan[1]);
            prefixLen = (p >= 8 && p <= 32) ? p : 24;
        } catch (Exception e) {
            prefixLen = 24;
        }
        key = newKey();
        wrongKey = 0;

        ServerSocket ss = null;
        int p = BASE_PORT;
        for (int i = 0; i < PORT_TRIES && ss == null; i++, p++) {
            try {
                ServerSocket cand = new ServerSocket();
                cand.setReuseAddress(true);
                cand.bind(new InetSocketAddress(p));
                ss = cand;
                port = p;
            } catch (Exception ignored) {
                // 端口被占用 / 无网络权限 → 试下一个
            }
        }
        if (ss == null) return null;

        serverSocket = ss;
        running = true;
        // 持锁保活：会话期间即使 APP 退到后台，系统也不杀进程
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BellCalendar:ApiSession");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        }
        ApiLock.sessionStarted();   // 会话生效：之后 AI 的请求才会锁定手机端
        acceptThread = new Thread(this::acceptLoop, "cal-api-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return key;
    }

    public synchronized void stopSession() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        serverSocket = null;
        if (acceptThread != null) {
            acceptThread.interrupt();
            acceptThread = null;
        }
        key = "";
        wrongKey = 0;
        if (wakeLock != null) {
            try { wakeLock.release(); } catch (Exception ignored) { }
            wakeLock = null;
        }
        // 会话结束 → 立刻解除「AI 操作中」锁定，把手机还给用户
        ApiLock.sessionStopped();
    }

    private String newKey() {
        byte[] b = new byte[8];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x & 0xFF));
        return sb.toString();
    }

    // ==================== 局域网地址检测 ====================

    /**
     * 找本机局域网 IPv4 与其掩码前缀。优先 wlan/eth 网卡，其次任意内网地址；排除蜂窝网卡。
     * 返回 {ip, prefixLength}，没有 WiFi/内网时返回 null。
     */
    private static String[] detectLan() {
        List<NetworkInterface> all = new ArrayList<>();
        try {
            java.util.Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            if (en == null) return null;
            while (en.hasMoreElements()) {
                NetworkInterface n = en.nextElement();
                try {
                    if (n.isUp() && !n.isLoopback()) all.add(n);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            return null;
        }

        // 第一轮：WiFi / 有线 / 热点网卡
        for (NetworkInterface n : all) {
            String name = n.getName() == null ? "" : n.getName().toLowerCase(Locale.ROOT);
            if (name.startsWith("wlan") || name.startsWith("eth")
                    || name.startsWith("swlan") || name.startsWith("ap")) {
                String[] r = pickIpv4(n);
                if (r != null) return r;
            }
        }
        // 第二轮：任意内网地址（跳过蜂窝、虚拟网卡）
        for (NetworkInterface n : all) {
            String name = n.getName() == null ? "" : n.getName().toLowerCase(Locale.ROOT);
            if (name.startsWith("rmnet") || name.startsWith("ccmni")
                    || name.startsWith("pdp") || name.startsWith("dummy")
                    || name.startsWith("tun") || name.startsWith("ppp")) {
                continue;
            }
            String[] r = pickIpv4(n);
            if (r != null) return r;
        }
        return null;
    }

    private static String[] pickIpv4(NetworkInterface n) {
        try {
            List<InterfaceAddress> list = n.getInterfaceAddresses();
            if (list == null) return null;
            for (InterfaceAddress ia : list) {
                InetAddress a = ia.getAddress();
                if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                    return new String[]{
                            a.getHostAddress(),
                            String.valueOf(ia.getNetworkPrefixLength())
                    };
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 来源 IP 是否与本机处于同一网段（IPv4） */
    static boolean inSubnet(String clientIp, String myIp, int prefix) {
        try {
            byte[] c = InetAddress.getByName(clientIp).getAddress();
            byte[] m = InetAddress.getByName(myIp).getAddress();
            if (c.length != 4 || m.length != 4) return false;
            if (prefix <= 0 || prefix > 32) prefix = 24;
            int full = prefix / 8;
            int rem = prefix % 8;
            for (int i = 0; i < full; i++) {
                if (c[i] != m[i]) return false;
            }
            if (rem != 0) {
                int mask = (0xFF << (8 - rem)) & 0xFF;
                if ((c[full] & mask) != (m[full] & mask)) return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isLanClient(String ip) {
        if (ip == null || ip.isEmpty()) return false;
        if (ip.equals("127.0.0.1") || ip.equals("::1") || ip.equals("0.0.0.0")) return true;
        // 放宽：不再按严格掩码切分子网（同一交换机下不同 /24 网段也能互通，
        // 按掩码会被误判成不同段）。只要是 RFC1918 私有地址就放行——
        // 请求能到达本服务本身就说明网络是通的；真连不上时请求到不了，AI 侧会收到连接失败。
        return isPrivateIp(ip);
    }

    /** RFC1918 私有地址：10/8、172.16/12、192.168/16 */
    private static boolean isPrivateIp(String ip) {
        try {
            byte[] b = InetAddress.getByName(ip).getAddress();
            if (b.length != 4) return false;
            int a = b[0] & 0xFF, c = b[1] & 0xFF;
            if (a == 10) return true;
            if (a == 172 && c >= 16 && c <= 31) return true;
            if (a == 192 && c == 168) return true;
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static String normIp(String ip) {
        if (ip == null) return "";
        if (ip.startsWith("::ffff:")) return ip.substring(7);
        return ip;
    }

    // ==================== 连接处理 ====================

    private void acceptLoop() {
        while (running) {
            ServerSocket ss = serverSocket;
            if (ss == null) break;
            Socket s;
            try {
                s = ss.accept();
            } catch (IOException e) {
                break;   // socket 已关闭 / 停止会话
            }
            Thread t = new Thread(() -> serve(s), "cal-api-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    private void serve(Socket sock) {
        try (Socket s = sock) {
            s.setSoTimeout(10000);
            String ip = normIp(s.getInetAddress() == null ? "" : s.getInetAddress().getHostAddress());
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            Req req;
            try {
                req = readRequest(in);
            } catch (Exception e) {
                send(out, 400, errorJson("bad_request", "请求格式无法解析"));
                return;
            }
            handle(out, req, ip);
        } catch (Exception ignored) {
        }
    }

    private void handle(OutputStream out, Req req, String ip) throws IOException {
        // 浏览器跨域预检直接放行（不涉及数据）
        if ("OPTIONS".equals(req.method)) {
            send(out, 204, "");
            return;
        }
        if (!running) {
            send(out, 503, errorJson("service_stopped", "接口已停止，请在 APP 里重新生成连接信息"));
            return;
        }
        // 验证 1：同一局域网
        if (!isLanClient(ip)) {
            send(out, 403, errorJson("not_in_lan",
                    "连接不上：来源 " + ip + " 不是内网地址。请确认设备与手机在同一局域网"
                            + "（同一 WiFi 或经交换机互通），且手机 WiFi 已连通"));
            return;
        }
        // 验证 2：密钥
        String sent = req.headers.get("x-api-key");
        if (sent == null || sent.trim().isEmpty()) sent = req.query.get("key");
        if (sent == null || !equalsSafe(sent.trim(), key)) {
            wrongKey++;
            boolean closed = wrongKey >= MAX_WRONG_KEY;
            if (closed) stopSession();
            send(out, 401, errorJson("invalid_key",
                    "访问密钥不正确" + (closed ? "，错误次数过多，接口已自动关闭" : "")));
            return;
        }
        // 验证 3：会话已开启即允许操作（用户点「生成连接信息」就是明确授权后台操作）
        // 不再要求 APP 在前台——用户可能切到别的 App 用电脑调接口，只要进程没被杀就能用。
        // WakeLock 保活：会话期间系统不会杀后台进程。
        // 三重校验全过 → 界面进入「AI 操作中」锁定态（遮罩 + 手机端不可操作）
        ApiLock.noteRequest(describe(req));
        route(out, req);
    }

    /** 把本次请求翻成一句人话，显示在手机遮罩的「最近操作」上 */
    private static String describe(Req req) {
        String path = req.path == null ? "/" : req.path;
        String m = req.method == null ? "GET" : req.method;
        if (path.endsWith("/ping")) return "AI 已连上，正在检测接口";
        boolean isAlarms = path.contains("/alarms") || path.contains("/reminders");
        if (!isAlarms) return "AI 正在调用接口";
        String[] seg = path.split("/");
        boolean hasId = seg.length >= 4 && !seg[3].isEmpty();
        if ("GET".equals(m)) return hasId ? "AI 正在读取一条提醒" : "AI 正在读取提醒列表";
        if ("POST".equals(m)) return "AI 正在新建提醒";
        if ("PUT".equals(m) || "PATCH".equals(m)) return "AI 正在修改提醒";
        if ("DELETE".equals(m)) return "AI 正在删除提醒";
        return "AI 正在调用接口";
    }

    private static boolean equalsSafe(String a, String b) {
        if (a == null || b == null) return false;
        int diff = a.length() ^ b.length();
        for (int i = 0; i < Math.min(a.length(), b.length()); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    private void route(OutputStream out, Req req) throws IOException {
        String path = (req.path == null || req.path.isEmpty()) ? "/" : req.path;
        while (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        String[] seg = path.split("/");
        // 期望形状："" + "api" + 资源 (+ id)
        boolean api = seg.length >= 3 && "api".equals(seg[1]);

        if (api && seg.length == 3 && "ping".equals(seg[2])) {
            if (!"GET".equals(req.method)) { send(out, 405, errorJson("bad_method", "ping 只支持 GET")); return; }
            ping(out);
            return;
        }
        if (api && seg.length == 3 && "doc".equals(seg[2])) {
            if (!"GET".equals(req.method)) { send(out, 405, errorJson("bad_method", "doc 只支持 GET")); return; }
            doc(out);
            return;
        }
        if (api && seg.length == 3 && ("alarms".equals(seg[2]) || "reminders".equals(seg[2]))) {
            if ("GET".equals(req.method)) { list(out); return; }
            if ("POST".equals(req.method)) { create(out, req); return; }
            send(out, 405, errorJson("bad_method", "该地址支持 GET / POST"));
            return;
        }
        if (api && seg.length == 4 && ("alarms".equals(seg[2]) || "reminders".equals(seg[2]))) {
            long id;
            try {
                id = Long.parseLong(seg[3]);
            } catch (NumberFormatException e) {
                send(out, 400, errorJson("bad_id", "id 必须是数字：" + seg[3]));
                return;
            }
            if ("GET".equals(req.method)) { get(out, id); return; }
            if ("PUT".equals(req.method) || "PATCH".equals(req.method)) { update(out, req, id); return; }
            if ("DELETE".equals(req.method)) { delete(out, id); return; }
            send(out, 405, errorJson("bad_method", "该地址支持 GET / PUT / DELETE"));
            return;
        }
        send(out, 404, errorJson("not_found",
                "没有这个接口：" + req.method + " " + path + "。可用：GET /api/ping、GET /api/doc、GET|POST /api/alarms、"
                        + "GET|PUT|DELETE /api/alarms/{id}"));
    }

    private void ping(OutputStream out) throws IOException {
        JSONObject o = okJson();
        try {
            o.put("app", "日历闹钟");
            o.put("edition", "接口版");
            o.put("version", versionName());
            o.put("serverTime", ApiData.fmtTimeFull(System.currentTimeMillis()));
            o.put("timeZone", ApiData.timeZoneText());
            o.put("lanIp", lanIp);
            o.put("port", port);
            o.put("count", AlarmStore.load(app).size());
            o.put("exactAlarm", AlarmScheduler.canExact(app));
            o.put("calendarSynced", com.bellcalendar.alarm.util.SystemCalendarUtil.hasWritePermission(app));
            // 界面锁定状态：AI 每次请求都会让手机端上锁，这里回给 AI 便于它自知
            o.put("uiLocked", ApiLock.isLocked());
            o.put("uiAutoUnlockSeconds", ApiLock.IDLE_UNLOCK_MS / 1000);
        } catch (Exception ignored) {
        }
        send(out, 200, o.toString());
    }

    private void doc(OutputStream out) throws IOException {
        JSONObject o = okJson();
        try {
            o.put("doc", ApiCredentials.fullDoc());
        } catch (Exception ignored) {
        }
        send(out, 200, o.toString());
    }

    private void list(OutputStream out) throws IOException {
        JSONObject o = okJson();
        try {
            o.put("count", AlarmStore.load(app).size());
            o.put("alarms", ApiData.listJson(app));
            o.put("serverTime", ApiData.fmtTime(System.currentTimeMillis()));
        } catch (Exception ignored) {
        }
        send(out, 200, o.toString());
    }

    private void get(OutputStream out, long id) throws IOException {
        AlarmStore.Alarm a = AlarmStore.get(app, id);
        if (a == null) {
            send(out, 404, errorJson("not_found", "没有 id=" + id + " 的提醒"));
            return;
        }
        JSONObject o = okJson();
        try { o.put("alarm", ApiData.toJson(a)); } catch (Exception ignored) { }
        send(out, 200, o.toString());
    }

    private void create(OutputStream out, Req req) throws IOException {
        try {
            JSONObject in = parseBody(req);
            AlarmStore.Alarm a = ApiData.create(app, in);
            JSONObject o = okJson();
            o.put("id", a.id);
            o.put("alarm", ApiData.toJson(a));
            o.put("uiNote", LOCK_NOTE);
            if (!AlarmScheduler.canExact(app)) {
                o.put("warning", "系统未允许精确闹钟，提醒可能不会准点响，请在 APP 里授权");
            }
            send(out, 201, o.toString());
            ApiLock.noteRequest("AI 新建了「" + safeTitle(a.title) + "」");
            notifyChanged();
        } catch (ApiException e) {
            send(out, e.status, errorJson(e.error, e.getMessage()));
        } catch (Exception e) {
            send(out, 400, errorJson("bad_json", "请求体不是合法 JSON：" + e.getMessage()));
        }
    }

    private void update(OutputStream out, Req req, long id) throws IOException {
        try {
            JSONObject in = parseBody(req);
            AlarmStore.Alarm a = ApiData.update(app, id, in);
            JSONObject o = okJson();
            o.put("id", a.id);
            o.put("alarm", ApiData.toJson(a));
            o.put("uiNote", LOCK_NOTE);
            send(out, 200, o.toString());
            ApiLock.noteRequest("AI 修改了「" + safeTitle(a.title) + "」");
            notifyChanged();
        } catch (ApiException e) {
            send(out, e.status, errorJson(e.error, e.getMessage()));
        } catch (Exception e) {
            send(out, 400, errorJson("bad_json", "请求体不是合法 JSON：" + e.getMessage()));
        }
    }

    private void delete(OutputStream out, long id) throws IOException {
        AlarmStore.Alarm old = AlarmStore.get(app, id);   // 先记下名称，删除后好在遮罩上显示
        boolean done = ApiData.delete(app, id);
        if (!done) {
            send(out, 404, errorJson("not_found", "没有 id=" + id + " 的提醒"));
            return;
        }
        JSONObject o = okJson();
        try {
            o.put("deletedId", id);
            o.put("uiNote", LOCK_NOTE);
        } catch (Exception ignored) { }
        send(out, 200, o.toString());
        ApiLock.noteRequest("AI 删除了「"
                + safeTitle(old == null ? ("id=" + id) : old.title) + "」");
        notifyChanged();
    }

    /** 遮罩上的名称要短，避免超长标题把布局撑乱 */
    private static String safeTitle(String t) {
        if (t == null || t.trim().isEmpty()) return "未命名提醒";
        String s = t.trim();
        return s.length() <= 12 ? s : s.substring(0, 12) + "…";
    }

    // ==================== JSON 小工具 ====================

    private static JSONObject okJson() {
        JSONObject o = new JSONObject();
        try { o.put("ok", true); } catch (Exception ignored) { }
        return o;
    }

    private static String errorJson(String error, String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", error == null ? "error" : error);
            o.put("message", message == null ? "" : message);
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    private JSONObject parseBody(Req req) throws Exception {
        String b = req.body == null ? "" : req.body.trim();
        if (b.isEmpty()) throw new ApiException(400, "empty_body", "请求体是空的，需要一个 JSON 对象");
        if (!b.startsWith("{")) throw new ApiException(400, "bad_json", "请求体必须是 JSON 对象");
        return new JSONObject(b);
    }

    private void notifyChanged() {
        Runnable r = onChanged;
        if (r != null) main.post(r);
    }

    private String versionName() {
        try {
            return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    // ==================== HTTP 解析 / 应答 ====================

    private static final class Req {
        String method = "GET";
        String path = "/";
        final Map<String, String> headers = new LinkedHashMap<>();
        final Map<String, String> query = new LinkedHashMap<>();
        String body = "";
    }

    private static Req readRequest(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        byte[] buf = new byte[1];
        long total = 0;
        while (true) {
            int r = in.read(buf);
            if (r < 0) throw new IOException("eof");
            head.write(buf[0]);
            total++;
            if (total > MAX_HEAD) throw new IOException("head too large");
            if (buf[0] == '\n' && headDone(head.toByteArray(), false)) break;
        }
        byte[] raw = head.toByteArray();
        // 去掉结尾的空行
        String headStr = new String(raw, StandardCharsets.ISO_8859_1)
                .replace("\r\n", "\n").trim();
        String[] lines = headStr.split("\n");
        if (lines.length == 0) throw new IOException("empty");

        Req req = new Req();
        String[] first = lines[0].trim().split(" ");
        if (first.length >= 2) {
            req.method = first[0].toUpperCase(Locale.ROOT);
            String target = first[1];
            int q = target.indexOf('?');
            if (q >= 0) {
                parseQuery(target.substring(q + 1), req.query);
                target = target.substring(0, q);
            }
            req.path = target;
        }
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            int c = line.indexOf(':');
            if (c <= 0) continue;
            String name = line.substring(0, c).trim().toLowerCase(Locale.ROOT);
            String val = line.substring(c + 1).trim();
            req.headers.put(name, val);
        }
        int len = 0;
        try {
            String cl = req.headers.get("content-length");
            if (cl != null) len = Integer.parseInt(cl.trim());
        } catch (Exception ignored) {
        }
        if (len > MAX_BODY) throw new IOException("body too large");
        if (len > 0) {
            byte[] body = new byte[len];
            int off = 0;
            while (off < len) {
                int r = in.read(body, off, len - off);
                if (r < 0) break;
                off += r;
            }
            req.body = new String(body, 0, off, StandardCharsets.UTF_8);
        }
        return req;
    }

    /** 判断已读到的头部是否到了结束空行（支持 \r\n\r\n 与 \n\n） */
    private static boolean headDone(byte[] b, boolean unused) {
        int n = b.length;
        if (n >= 4 && b[n - 4] == '\r' && b[n - 3] == '\n' && b[n - 2] == '\r' && b[n - 1] == '\n') return true;
        return n >= 2 && b[n - 2] == '\n' && b[n - 1] == '\n';
    }

    private static void parseQuery(String q, Map<String, String> out) {
        for (String kv : q.split("&")) {
            if (kv.isEmpty()) continue;
            int i = kv.indexOf('=');
            String k = i < 0 ? kv : kv.substring(0, i);
            String v = i < 0 ? "" : kv.substring(i + 1);
            try {
                k = URLDecoder.decode(k, "UTF-8");
                v = URLDecoder.decode(v, "UTF-8");
            } catch (Exception ignored) {
            }
            out.put(k, v);
        }
    }

    private static void send(OutputStream out, int code, String json) throws IOException {
        byte[] body = json == null ? new byte[0] : json.getBytes(StandardCharsets.UTF_8);
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
        h.append("Content-Type: application/json; charset=utf-8\r\n");
        h.append("Content-Length: ").append(body.length).append("\r\n");
        h.append("Access-Control-Allow-Origin: *\r\n");
        h.append("Access-Control-Allow-Headers: X-Api-Key, Content-Type\r\n");
        h.append("Access-Control-Allow-Methods: GET, POST, PUT, DELETE, OPTIONS\r\n");
        h.append("Cache-Control: no-store\r\n");
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
        if (body.length > 0) out.write(body);
        out.flush();
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 201: return "Created";
            case 204: return "No Content";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 423: return "Locked";
            case 503: return "Service Unavailable";
            default: return "OK";
        }
    }

    /** 供界面提示用：本机局域网地址/网段描述 */
    public String lanText() {
        if (lanIp == null || lanIp.isEmpty()) return "未连接局域网";
        return lanIp + "/" + prefixLen;
    }
}
