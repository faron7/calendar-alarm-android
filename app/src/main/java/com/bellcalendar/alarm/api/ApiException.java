package com.bellcalendar.alarm.api;

/** 接口层异常：带 HTTP 状态码 + 机器可读的 error 代码 + 中文说明 */
public class ApiException extends Exception {

    public final int status;
    public final String error;

    public ApiException(int status, String error, String message) {
        super(message);
        this.status = status;
        this.error = error;
    }
}
