package com.misp.mspellcompat.sable;

import com.misp.mspellcompat.config.MSpellCompatConfig;
import com.misp.mspellcompat.util.MSpellCompatDebug;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.LinkedHashSet;

public final class TreePhysicsDamageBridge {
    private static final TagKey<Block> TREE_PHYSICS_LOGS = TagKey.create(
            Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath("treephysics", "logs")
    );
    private static final String FLOOD_FILL_UTIL_CLASS = "com.farcr.treephysics.api.util.FloodFillUtil";
    private static final int MAX_PLAYER_BREAK_SUPPRESSIONS_PER_LEVEL = 4096;
    private static final int MAX_TRIGGERS_PER_SERVER_TICK = 8;
    private static final int MAX_TRIGGERS_PER_LEVEL_PER_TICK = 1;
    private static final long MAX_QUEUE_AGE_TICKS = 40L;

    private static final ThreadLocal<Boolean> PROCESSING_TREE_PHYSICS = ThreadLocal.withInitial(() -> false);
    private static final Map<ServerLevel, LinkedHashMap<Long, PendingTrigger>> PENDING = new WeakHashMap<>();
    private static final Map<ServerLevel, Map<Long, Long>> BLOCK_REPLACEMENT_SUPPRESSIONS = new WeakHashMap<>();
    private static final Map<ServerLevel, Long> EXPLOSION_SUPPRESSION_TICKS = new WeakHashMap<>();

    private static volatile boolean apiResolved;
    private static volatile Method blockBrokenMethod;
    private static volatile boolean apiAvailable;

    private TreePhysicsDamageBridge() {
    }

    public static void onPlayerBreak(BlockEvent.BreakEvent event) {
        if (!isTreePhysicsLoaded() || !(event.getPlayer().level() instanceof ServerLevel level)) {
            return;
        }

        BlockPos pos = event.getPos();
        if (level.getBlockState(pos).is(TREE_PHYSICS_LOGS)) {
            suppressReplacement(level, pos);
        }
    }

    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (!isTreePhysicsLoaded()
                || !(event.getLevel() instanceof ServerLevel level)
                || !event.getExplosion().interactsWithBlocks()) {
            return;
        }

        LinkedHashSet<BlockPos> affectedLogs = new LinkedHashSet<>();

        // Собираем все затронутые брёвна до начала изменения мира.
        for (BlockPos affectedPos : event.getAffectedBlocks()) {
            BlockPos pos = affectedPos.immutable();

            if (level.getBlockState(pos).is(TREE_PHYSICS_LOGS)) {
                affectedLogs.add(pos);
            }
        }

        if (affectedLogs.isEmpty()) {
            return;
        }

        long gameTime = level.getGameTime();
        EXPLOSION_SUPPRESSION_TICKS.put(level, gameTime);

        LinkedHashMap<Long, PendingTrigger> pendingForLevel = PENDING.remove(level);
        if (pendingForLevel != null) {
            pendingForLevel.clear();
        }

        if (!MSpellCompatConfig.TREE_PHYSICS_DAMAGE_ENABLED.get()
                || !MSpellCompatConfig.TREE_PHYSICS_EXPLOSION_FELLING_ENABLED.get()) {
            return;
        }

        Vec3 origin = event.getExplosion().center();

        // Обрабатываем все оставшиеся в основном мире деревья.
        for (BlockPos pos : affectedLogs) {
            BlockState state = level.getBlockState(pos);

            // Предыдущий вызов TreePhysics мог уже перенести это дерево.
            if (!state.is(TREE_PHYSICS_LOGS)) {
                continue;
            }

            invokeTreePhysics(level, pos, state, origin);
        }
    }

    public static void beforeBlockReplacement(Level level, BlockPos pos, BlockState previousState, BlockState nextState) {
        if (!(level instanceof ServerLevel serverLevel) || !isTreePhysicsLoaded()
                || !previousState.is(TREE_PHYSICS_LOGS) || nextState.is(TREE_PHYSICS_LOGS)) {
            return;
        }

        if (consumeBlockReplacementSuppression(serverLevel, pos) || isExplosionSuppressionActive(serverLevel)) {
            return;
        }
        if (!MSpellCompatConfig.TREE_PHYSICS_DAMAGE_ENABLED.get()
                || !MSpellCompatConfig.TREE_PHYSICS_BLOCK_DAMAGE_FELLING_ENABLED.get()
                || Boolean.TRUE.equals(PROCESSING_TREE_PHYSICS.get()) || isTreePhysicsInternalMutation()) {
            return;
        }

        enqueue(serverLevel, pos, previousState, null, serverLevel.getGameTime(), false);
    }

    public static void onServerTickPost(ServerTickEvent.Post event) {
        if (!isTreePhysicsLoaded()) {
            return;
        }

        MinecraftServer server = event.getServer();
        cleanupExpiredSuppressions(server);
        int processed = 0;
        for (ServerLevel level : new ArrayList<>(PENDING.keySet())) {
            if (processed >= MAX_TRIGGERS_PER_SERVER_TICK) {
                break;
            }
            if (level.getServer() != server) {
                continue;
            }

            int processedForLevel = 0;
            LinkedHashMap<Long, PendingTrigger> positions = PENDING.get(level);
            if (positions == null || positions.isEmpty()) {
                PENDING.remove(level);
                continue;
            }

            long now = level.getGameTime();
            Iterator<Map.Entry<Long, PendingTrigger>> iterator = positions.entrySet().iterator();
            while (iterator.hasNext() && processed < MAX_TRIGGERS_PER_SERVER_TICK
                    && processedForLevel < MAX_TRIGGERS_PER_LEVEL_PER_TICK) {
                PendingTrigger pending = iterator.next().getValue();
                if (now <= pending.queuedAt()) {
                    continue;
                }

                iterator.remove();
                processed++;
                processedForLevel++;
                if (now - pending.queuedAt() > MAX_QUEUE_AGE_TICKS) {
                    continue;
                }
                if (!MSpellCompatConfig.TREE_PHYSICS_DAMAGE_ENABLED.get()
                        || (pending.explosion()
                        ? !MSpellCompatConfig.TREE_PHYSICS_EXPLOSION_FELLING_ENABLED.get()
                        : !MSpellCompatConfig.TREE_PHYSICS_BLOCK_DAMAGE_FELLING_ENABLED.get())) {
                    continue;
                }

                try {
                    processPendingTrigger(level, pending);
                } catch (RuntimeException exception) {
                    MSpellCompatDebug.log("tree_physics", "deferred_trigger_failed", "pos=" + pending.pos()
                            + ",cause=" + exception.getClass().getSimpleName() + ": "
                            + String.valueOf(exception.getMessage()));
                }
            }

            if (positions.isEmpty()) {
                PENDING.remove(level);
            }
        }
    }

    private static void processPendingTrigger(ServerLevel level, PendingTrigger pending) {
        if (!level.hasChunkAt(pending.pos())) {
            return;
        }

        if (level.getBlockState(pending.pos()).is(TREE_PHYSICS_LOGS)) {
            return;
        }

        invokeTreePhysics(level, pending.pos(), pending.brokenState(), pending.origin());
    }


    private static boolean enqueue(
            ServerLevel level,
            BlockPos pos,
            BlockState brokenState,
            Vec3 origin,
            long gameTime,
            boolean explosion
    ) {
        LinkedHashMap<Long, PendingTrigger> positions = PENDING.computeIfAbsent(level, ignored -> new LinkedHashMap<>());
        long key = pos.asLong();
        if (positions.containsKey(key)) {
            return false;
        }

        if (!positions.isEmpty()) {
            if (!explosion) {
                return false;
            }
            positions.entrySet().removeIf(entry -> !entry.getValue().explosion());
            if (!positions.isEmpty()) {
                return false;
            }
        }

        positions.put(key, new PendingTrigger(pos.immutable(), brokenState, origin, gameTime, explosion));
        return true;
    }

    private static void cleanupExpiredSuppressions(MinecraftServer server) {
        for (ServerLevel level : new ArrayList<>(EXPLOSION_SUPPRESSION_TICKS.keySet())) {
            if (level.getServer() == server && EXPLOSION_SUPPRESSION_TICKS.getOrDefault(level, Long.MIN_VALUE) < level.getGameTime()) {
                EXPLOSION_SUPPRESSION_TICKS.remove(level);
            }
        }

        for (ServerLevel level : new ArrayList<>(BLOCK_REPLACEMENT_SUPPRESSIONS.keySet())) {
            if (level.getServer() != server) {
                continue;
            }
            Map<Long, Long> positions = BLOCK_REPLACEMENT_SUPPRESSIONS.get(level);
            if (positions == null) {
                continue;
            }
            long now = level.getGameTime();
            positions.entrySet().removeIf(entry -> entry.getValue() < now);
            if (positions.isEmpty()) {
                BLOCK_REPLACEMENT_SUPPRESSIONS.remove(level);
            }
        }
    }

    private static void suppressReplacement(ServerLevel level, BlockPos pos) {
        Map<Long, Long> positions = BLOCK_REPLACEMENT_SUPPRESSIONS.computeIfAbsent(level, ignored -> new LinkedHashMap<>());
        long now = level.getGameTime();
        positions.entrySet().removeIf(entry -> entry.getValue() < now);
        while (positions.size() >= MAX_PLAYER_BREAK_SUPPRESSIONS_PER_LEVEL && !positions.isEmpty()) {
            positions.remove(positions.keySet().iterator().next());
        }
        positions.put(pos.asLong(), now);
    }

    private static boolean isExplosionSuppressionActive(ServerLevel level) {
        Long suppressedAt = EXPLOSION_SUPPRESSION_TICKS.get(level);
        return suppressedAt != null && suppressedAt >= level.getGameTime();
    }

    private static boolean consumeBlockReplacementSuppression(ServerLevel level, BlockPos pos) {
        Map<Long, Long> positions = BLOCK_REPLACEMENT_SUPPRESSIONS.get(level);
        if (positions == null) {
            return false;
        }

        long now = level.getGameTime();
        positions.entrySet().removeIf(entry -> entry.getValue() < now);
        Long expiresAt = positions.remove(pos.asLong());
        if (positions.isEmpty()) {
            BLOCK_REPLACEMENT_SUPPRESSIONS.remove(level);
        }
        return expiresAt != null && expiresAt >= now;
    }

    private static boolean isTreePhysicsInternalMutation() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (FLOOD_FILL_UTIL_CLASS.equals(frame.getClassName())) {
                return true;
            }
        }
        return false;
    }

    private static void invokeTreePhysics(ServerLevel level, BlockPos pos, BlockState brokenState, Vec3 origin) {
        if (Boolean.TRUE.equals(PROCESSING_TREE_PHYSICS.get()) || !resolveApi()) {
            return;
        }

        PROCESSING_TREE_PHYSICS.set(true);
        try {
            blockBrokenMethod.invoke(null, level, pos, brokenState, origin, false);
        } catch (IllegalAccessException | InvocationTargetException exception) {
            Throwable cause = exception instanceof InvocationTargetException invocation && invocation.getCause() != null
                    ? invocation.getCause() : exception;
            MSpellCompatDebug.log("tree_physics", "damage_felling_failed", "pos=" + pos + ",cause="
                    + cause.getClass().getSimpleName() + ": " + String.valueOf(cause.getMessage()));
        } finally {
            PROCESSING_TREE_PHYSICS.remove();
        }
    }

    private static boolean resolveApi() {
        if (apiResolved) {
            return apiAvailable;
        }
        synchronized (TreePhysicsDamageBridge.class) {
            if (apiResolved) {
                return apiAvailable;
            }
            try {
                Class<?> utility = Class.forName(
                        FLOOD_FILL_UTIL_CLASS,
                        true,
                        TreePhysicsDamageBridge.class.getClassLoader()
                );
                blockBrokenMethod = utility.getMethod(
                        "blockBroken",
                        ServerLevel.class,
                        BlockPos.class,
                        BlockState.class,
                        Vec3.class,
                        boolean.class
                );
                apiAvailable = true;
            } catch (ReflectiveOperationException | LinkageError exception) {
                apiAvailable = false;
                MSpellCompatDebug.log("tree_physics", "api_unavailable", "cause="
                        + exception.getClass().getSimpleName() + ": " + String.valueOf(exception.getMessage()));
            } finally {
                apiResolved = true;
            }
            return apiAvailable;
        }
    }

    private static boolean isTreePhysicsLoaded() {
        return ModList.get().isLoaded("treephysics");
    }

    private record PendingTrigger(BlockPos pos, BlockState brokenState, Vec3 origin, long queuedAt, boolean explosion) {
    }
}
