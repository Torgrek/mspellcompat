package com.misp.mspellcompat.logging;

import java.util.concurrent.atomic.AtomicBoolean;

/** Exact predicates for log noise that is known to repeat during chunk generation. */
public final class MSpellKnownLogSpamRules {
    private static final AtomicBoolean SOURCE_SKIP_MARKER_REPORTED = new AtomicBoolean();
    private static final String UNKNOWN_ATTRIBUTE_TEMPLATE = "Ignoring unknown attribute '{}'";
    private static final String ATTRIBUTE_LOGGER = "net.minecraft.world.entity.ai.attributes.AttributeMap";
    private static final String LEGACY_ENTITY_GRAVITY = "forge:entity_gravity";
    private static final String LEGACY_STEP_HEIGHT = "forge:step_height_addition";
    private static final String LEGACY_ENTITY_GRAVITY_FORMATTED = "Ignoring unknown attribute 'forge:entity_gravity'";
    private static final String LEGACY_STEP_HEIGHT_FORMATTED = "Ignoring unknown attribute 'forge:step_height_addition'";

    private static final String HORSE_LOGGER = "icys-better-horses/spawn";
    private static final String HORSE_WORLDGEN_PREFIX =
            "[HORSE_NATURAL_SPAWN] reason=CHUNK_GENERATION ";
    private static final String HORSE_WORLDGEN_TEMPLATE_PREFIX =
            "[HORSE_NATURAL_SPAWN] reason={}";

    private MSpellKnownLogSpamRules() {
    }

    /** Emits the source-interception marker only once across all world-generation workers. */
    public static boolean markSourceSkipMarkerOnce() {
        return SOURCE_SKIP_MARKER_REPORTED.compareAndSet(false, true);
    }

    /**
     * True only for the two stale Forge attribute IDs seen in old entity NBT. The Mixin
     * uses this before calling Logger.warn, so these two logging calls are never made.
     */
    public static boolean shouldSuppressLegacyAttributeWarning(String template, Object attribute) {
        if (!UNKNOWN_ATTRIBUTE_TEMPLATE.equals(template) || attribute == null) {
            return false;
        }
        String id = String.valueOf(attribute);
        return LEGACY_ENTITY_GRAVITY.equals(id) || LEGACY_STEP_HEIGHT.equals(id);
    }

    /** Fallback for output suppression if the source-level Mixin redirect cannot apply. */
    public static boolean shouldSuppressLegacyAttributeWarningTemplate(
            String loggerName, String levelName, String template, Object[] parameters) {
        return ATTRIBUTE_LOGGER.equals(loggerName)
                && "WARN".equals(levelName)
                && parameters != null
                && parameters.length > 0
                && shouldSuppressLegacyAttributeWarning(template, parameters[0]);
    }

    /** Fallback for Log4j events that have already formatted their parameterized message. */
    public static boolean shouldSuppressLegacyAttributeWarningFormatted(
            String loggerName, String levelName, String formattedMessage) {
        return ATTRIBUTE_LOGGER.equals(loggerName)
                && "WARN".equals(levelName)
                && (LEGACY_ENTITY_GRAVITY_FORMATTED.equals(formattedMessage)
                    || LEGACY_STEP_HEIGHT_FORMATTED.equals(formattedMessage));
    }

    public static boolean shouldSuppressHorseWorldgen(
            String loggerName, String levelName, String formattedMessage) {
        return HORSE_LOGGER.equals(loggerName)
                && "INFO".equals(levelName)
                && formattedMessage != null
                && formattedMessage.startsWith(HORSE_WORLDGEN_PREFIX);
    }

    public static boolean shouldSuppressHorseWorldgenTemplate(
            String loggerName, String levelName, String template, Object[] parameters) {
        return HORSE_LOGGER.equals(loggerName)
                && "INFO".equals(levelName)
                && template != null
                && template.startsWith(HORSE_WORLDGEN_TEMPLATE_PREFIX)
                && parameters != null
                && parameters.length > 0
                && "CHUNK_GENERATION".equals(String.valueOf(parameters[0]));
    }
}
