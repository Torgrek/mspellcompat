package com.misp.mspellcompat.logging;

public final class MSpellKnownLogSpamFilterTest {
    public static void main(String[] args) {
        String template = "Ignoring unknown attribute '{}'";
        assertTrue(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarning(
                template, "forge:entity_gravity"));
        assertTrue(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarning(
                template, "forge:step_height_addition"));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarning(
                template, "mod:custom_attribute"));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarning(
                "Ignoring malformed attribute '{}'", "forge:entity_gravity"));

        String attributeLogger = "net.minecraft.world.entity.ai.attributes.AttributeMap";
        assertTrue(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningTemplate(
                attributeLogger, "WARN", template, new Object[]{"forge:entity_gravity"}));
        assertTrue(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningTemplate(
                attributeLogger, "WARN", template, new Object[]{"forge:step_height_addition"}));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningTemplate(
                attributeLogger, "WARN", template, new Object[]{"mod:other_attribute"}));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningTemplate(
                attributeLogger, "INFO", template, new Object[]{"forge:entity_gravity"}));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningTemplate(
                "other/logger", "WARN", template, new Object[]{"forge:entity_gravity"}));
        assertTrue(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningFormatted(
                attributeLogger, "WARN", "Ignoring unknown attribute 'forge:entity_gravity'"));
        assertTrue(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningFormatted(
                attributeLogger, "WARN", "Ignoring unknown attribute 'forge:step_height_addition'"));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningFormatted(
                attributeLogger, "WARN", "Ignoring unknown attribute 'mod:other_attribute'"));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressLegacyAttributeWarningFormatted(
                attributeLogger, "INFO", "Ignoring unknown attribute 'forge:entity_gravity'"));

        String logger = "icys-better-horses/spawn";
        String formatted = "[HORSE_NATURAL_SPAWN] reason=CHUNK_GENERATION pos=BlockPos{x=0, y=64, z=0}";
        assertTrue(MSpellKnownLogSpamRules.shouldSuppressHorseWorldgen(logger, "INFO", formatted));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressHorseWorldgen(logger, "WARN", formatted));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressHorseWorldgen("other/logger", "INFO", formatted));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressHorseWorldgen(
                logger, "INFO", "[HORSE_NATURAL_SPAWN] reason=COMMAND pos=BlockPos{x=0, y=64, z=0}"));

        String parameterized = "[HORSE_NATURAL_SPAWN] reason={} pos={} biome={} breed={} coat={}";
        assertTrue(MSpellKnownLogSpamRules.shouldSuppressHorseWorldgenTemplate(
                logger, "INFO", parameterized,
                new Object[]{"CHUNK_GENERATION", "pos", "biome", "breed", "coat"}));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressHorseWorldgenTemplate(
                logger, "INFO", parameterized,
                new Object[]{"NATURAL_SPAWN", "pos", "biome", "breed", "coat"}));
        assertFalse(MSpellKnownLogSpamRules.shouldSuppressHorseWorldgenTemplate(
                "other/logger", "INFO", parameterized,
                new Object[]{"CHUNK_GENERATION", "pos", "biome", "breed", "coat"}));

        assertTrue(MSpellKnownLogSpamRules.markSourceSkipMarkerOnce());
        assertFalse(MSpellKnownLogSpamRules.markSourceSkipMarkerOnce());

        System.out.println("MSpell known log spam rule tests passed");
    }

    private static void assertTrue(boolean value) {
        if (!value) throw new AssertionError("Expected true");
    }

    private static void assertFalse(boolean value) {
        if (value) throw new AssertionError("Expected false");
    }
}
