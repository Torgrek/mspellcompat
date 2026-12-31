package org.slf4j;

public interface Logger {
    void info(String message);
    void info(String message, Object... args);
    void warn(String message);
    void warn(String message, Throwable failure);
    void warn(String message, Object... args);
    void error(String message);
    void error(String message, Object... args);
}
