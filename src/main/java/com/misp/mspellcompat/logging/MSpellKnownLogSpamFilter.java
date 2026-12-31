package com.misp.mspellcompat.logging;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.message.Message;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Logger-scoped output fallback for the exact AttributeMap and Icy's Better Horses noise.
 * The AttributeMap Mixin also attempts to skip the two expected Logger.warn calls at source.
 */
public final class MSpellKnownLogSpamFilter extends AbstractFilter {
    private static final String HORSE_LOGGER = "icys-better-horses/spawn";
    private static final String ATTRIBUTE_LOGGER = "net.minecraft.world.entity.ai.attributes.AttributeMap";
    private static final AtomicBoolean INSTALLED = new AtomicBoolean();
    private static final AtomicBoolean INSTALLATION_REPORTED = new AtomicBoolean();
    private static final MSpellKnownLogSpamFilter INSTANCE = new MSpellKnownLogSpamFilter();

    private MSpellKnownLogSpamFilter() {
    }

    /** Attach only to the two exact target loggers; do not mutate the global Log4j context. */
    public static void install() {
        if (!INSTALLED.compareAndSet(false, true)) {
            return;
        }

        try {
            org.apache.logging.log4j.spi.LoggerContext context = LogManager.getContext(false);
            if (!(context instanceof LoggerContext coreContext)) {
                INSTALLED.set(false);
                return;
            }

            Logger attributeLogger = coreContext.getLogger(ATTRIBUTE_LOGGER);
            attributeLogger.addFilter(INSTANCE);
            Logger horseLogger = coreContext.getLogger(HORSE_LOGGER);
            horseLogger.addFilter(INSTANCE);
            if (INSTALLATION_REPORTED.compareAndSet(false, true)) {
                System.getLogger(MSpellKnownLogSpamFilter.class.getName()).log(
                        System.Logger.Level.INFO,
                        "Installed per-logger world-generation log filters on "
                                + ATTRIBUTE_LOGGER + " and " + HORSE_LOGGER
                );
            }
        } catch (LinkageError | RuntimeException failure) {
            INSTALLED.set(false);
            System.getLogger(MSpellKnownLogSpamFilter.class.getName()).log(
                    System.Logger.Level.WARNING,
                    "Could not install targeted world-generation log filters",
                    failure
            );
        }
    }

    @Override
    public Result filter(LogEvent event) {
        if (event == null || event.getMessage() == null) {
            return Result.NEUTRAL;
        }
        return resultFor(
                event.getLoggerName(),
                event.getLevel(),
                event.getMessage().getFormattedMessage()
        );
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, Message message, Throwable thrown) {
        if (message == null) {
            return Result.NEUTRAL;
        }
        return resultFor(
                logger == null ? null : logger.getName(),
                level,
                message.getFormattedMessage()
        );
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message, new Object[0]);
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object... parameters) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message, parameters);
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message, new Object[]{p0});
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message, Object p0, Object p1) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message, new Object[]{p0, p1});
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message,
                         Object p0, Object p1, Object p2) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message, new Object[]{p0, p1, p2});
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message,
                         Object p0, Object p1, Object p2, Object p3) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message,
                new Object[]{p0, p1, p2, p3});
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message,
                         Object p0, Object p1, Object p2, Object p3, Object p4) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message,
                new Object[]{p0, p1, p2, p3, p4});
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message,
                         Object p0, Object p1, Object p2, Object p3, Object p4, Object p5) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message,
                new Object[]{p0, p1, p2, p3, p4, p5});
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message,
                         Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message,
                new Object[]{p0, p1, p2, p3, p4, p5, p6});
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message,
                         Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message,
                new Object[]{p0, p1, p2, p3, p4, p5, p6, p7});
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message,
                         Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7, Object p8) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message,
                new Object[]{p0, p1, p2, p3, p4, p5, p6, p7, p8});
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String message,
                         Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7, Object p8, Object p9) {
        return resultForTemplate(logger == null ? null : logger.getName(), level, message,
                new Object[]{p0, p1, p2, p3, p4, p5, p6, p7, p8, p9});
    }

    private static Result resultFor(String loggerName, Level level, String message) {
        String levelName = level == null ? null : level.name();
        if (MSpellKnownLogSpamRules.shouldSuppressHorseWorldgen(loggerName, levelName, message)
                || MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningFormatted(
                        loggerName, levelName, message)) {
            return Result.DENY;
        }
        return Result.NEUTRAL;
    }

    private static Result resultForTemplate(String loggerName, Level level, String message, Object[] parameters) {
        String levelName = level == null ? null : level.name();
        if (MSpellKnownLogSpamRules.shouldSuppressHorseWorldgenTemplate(
                    loggerName, levelName, message, parameters)
                || MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningTemplate(
                    loggerName, levelName, message, parameters)) {
            return Result.DENY;
        }
        return Result.NEUTRAL;
    }
}
