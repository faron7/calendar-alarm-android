package com.bellcalendar.alarm.util;

import java.util.Random;

/**
 * 防误关验证：随机加减法数学题（答案 1~99），关掉提醒前必须答对。
 */
public class VerifyUtil {

    public static class Question {
        public final String text;
        public final int answer;

        Question(String text, int answer) {
            this.text = text;
            this.answer = answer;
        }
    }

    private static final Random RND = new Random();

    public static Question gen() {
        int a = 1 + RND.nextInt(20);
        int b = 1 + RND.nextInt(20);
        boolean add = RND.nextBoolean();
        if (add) {
            return new Question(a + " + " + b + " = ?", a + b);
        } else {
            int big = Math.max(a, b), small = Math.min(a, b);
            return new Question(big + " − " + small + " = ?", big - small);
        }
    }
}
