package com.playerportals.util;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffectType;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Centralizes all version-dependent API access via reflection.
 * Enables the plugin to compile against 1.13.2 API while running
 * on any server from 1.13.2 through 1.21.x (Paper or Spigot).
 */
public final class VersionHelper {

    private static PotionEffectType nauseaEffect;
    private static Method teleportAsyncMethod;
    private static Method getChunkAtAsyncMethod;
    private static boolean initialized = false;

    private VersionHelper() {}

    /**
     * Must be called once during plugin enable to probe the runtime
     * server for available APIs. All results are cached for the
     * lifetime of the plugin.
     */
    public static void init(Plugin plugin) {
        if (initialized) return;
        initialized = true;

        // --- PotionEffectType: NAUSEA (1.20+) vs CONFUSION (1.13–1.19) ---
        nauseaEffect = resolveNauseaEffect(plugin);

        // --- Paper's Entity#teleportAsync(Location) ---
        try {
            teleportAsyncMethod = org.bukkit.entity.Entity.class.getMethod("teleportAsync", Location.class);
            plugin.getLogger().info("[VersionHelper] Paper teleportAsync detected.");
        } catch (NoSuchMethodException e) {
            teleportAsyncMethod = null;
            plugin.getLogger().info("[VersionHelper] teleportAsync not available — using synchronous teleport.");
        }

        // --- Paper's World#getChunkAtAsync(int, int) ---
        try {
            getChunkAtAsyncMethod = World.class.getMethod("getChunkAtAsync", int.class, int.class);
            plugin.getLogger().info("[VersionHelper] Paper getChunkAtAsync detected.");
        } catch (NoSuchMethodException e) {
            getChunkAtAsyncMethod = null;
            plugin.getLogger().info("[VersionHelper] getChunkAtAsync not available — using synchronous chunk loading.");
        }
    }

    /**
     * Returns the PotionEffectType for nausea/confusion, compatible with
     * all versions from 1.13.2 through 1.21.x.
     */
    public static PotionEffectType getNauseaEffect() {
        return nauseaEffect;
    }

    /**
     * Teleports an entity asynchronously if Paper's teleportAsync is available,
     * otherwise falls back to synchronous teleport on the main thread.
     *
     * @param entity   the entity to teleport
     * @param location the destination
     * @param plugin   the owning plugin (for scheduling fallback)
     * @param callback called with true on success, false on failure
     */
    @SuppressWarnings("unchecked")
    public static void teleportEntity(org.bukkit.entity.Entity entity, Location location, Plugin plugin, Consumer<Boolean> callback) {
        if (teleportAsyncMethod != null) {
            try {
                CompletableFuture<Boolean> future =
                        (CompletableFuture<Boolean>) teleportAsyncMethod.invoke(entity, location);
                future.thenAccept(callback);
                return;
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "[VersionHelper] teleportAsync failed, falling back to sync", e);
            }
        }
        // Synchronous fallback — must run on the main thread
        Bukkit.getScheduler().runTask(plugin, () -> {
            boolean success = entity.teleport(location);
            callback.accept(success);
        });
    }

    /**
     * Loads a chunk asynchronously if Paper's getChunkAtAsync is available,
     * otherwise loads it synchronously and immediately runs the callback.
     *
     * @param world    the world
     * @param chunkX   chunk X coordinate
     * @param chunkZ   chunk Z coordinate
     * @param plugin   the owning plugin
     * @param callback called once the chunk is available
     */
    public static void getChunkAtAsync(World world, int chunkX, int chunkZ, Plugin plugin, Runnable callback) {
        if (getChunkAtAsyncMethod != null) {
            try {
                CompletableFuture<?> future =
                        (CompletableFuture<?>) getChunkAtAsyncMethod.invoke(world, chunkX, chunkZ);
                future.thenAccept(chunk -> {
                    // Paper's callback may not be on the main thread — schedule back
                    Bukkit.getScheduler().runTask(plugin, callback);
                });
                return;
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "[VersionHelper] getChunkAtAsync failed, falling back to sync", e);
            }
        }
        // Synchronous fallback — load chunk and run callback immediately
        world.getChunkAt(chunkX, chunkZ);
        Bukkit.getScheduler().runTask(plugin, callback);
    }

    // ---- Private helpers ----

    private static PotionEffectType resolveNauseaEffect(Plugin plugin) {
        // Try 1.20+ field name first
        PotionEffectType type = tryGetField("NAUSEA");
        if (type != null) {
            plugin.getLogger().info("[VersionHelper] Using PotionEffectType.NAUSEA (1.20+).");
            return type;
        }
        // Fall back to pre-1.20 field name
        type = tryGetField("CONFUSION");
        if (type != null) {
            plugin.getLogger().info("[VersionHelper] Using PotionEffectType.CONFUSION (pre-1.20).");
            return type;
        }
        // Last resort — this should never happen on a valid server
        plugin.getLogger().warning("[VersionHelper] Could not resolve nausea PotionEffectType!");
        return null;
    }

    private static PotionEffectType tryGetField(String fieldName) {
        try {
            Field field = PotionEffectType.class.getField(fieldName);
            return (PotionEffectType) field.get(null);
        } catch (NoSuchFieldException | IllegalAccessException e) {
            return null;
        }
    }
}
