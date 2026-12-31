package org.slf4j;
public interface Logger {
    default void warn(String message, Object... args) {}
    default void error(String message, Object... args) {}
    default void info(String message, Object... args) {}
}
