package com.mojang.logging;

import org.slf4j.Logger;

public final class LogUtils {
    private static final Logger LOGGER = new Logger() {
        @Override public void info(String message) { System.out.println(message); }
        @Override public void info(String message, Object... args) { System.out.println(format(message, args)); }
        @Override public void warn(String message) { System.err.println(message); }
        @Override public void warn(String message, Throwable failure) {
            System.err.println(message);
            failure.printStackTrace(System.err);
        }
        @Override public void warn(String message, Object... args) { System.err.println(format(message, args)); }
        @Override public void error(String message) { System.err.println(message); }
        @Override public void error(String message, Object... args) { System.err.println(format(message, args)); }
        private String format(String message, Object... args) {
            String result = message;
            for (Object arg : args) result = result.replaceFirst("\\{\\}", java.util.regex.Matcher.quoteReplacement(String.valueOf(arg)));
            return result;
        }
    };

    private LogUtils() {
    }

    public static Logger getLogger() {
        return LOGGER;
    }
}
