package com.playerportals.manager;

import com.playerportals.PlayerPortalsPlugin;
import com.playerportals.config.PortalConfig;
import org.bukkit.Axis;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Orientable;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static com.playerportals.manager.ActivePortal.chunkKey;

public class PortalManager {

    private final PlayerPortalsPlugin plugin;
    private final List<ActivePortal> activePortals = new ArrayList<>();

    // Spatial index: chunk key -> portals overlapping that chunk (O(1) lookups)
    private final Map<Long, List<ActivePortal>> portalsByChunk = new HashMap<>();

    // Index: configId -> list of portals (for fast linking lookups instead of scanning all portals)
    private final Map<String, List<ActivePortal>> portalsByConfig = new HashMap<>();

    // Reverse link map: portalId -> set of IDs that link TO this portal (O(1) check in removePortal)
    private final Map<UUID, Set<UUID>> reverseLinks = new HashMap<>();

    // Dirty flag for debounced saving — avoids rewriting data.yml on every single change
    private boolean dirty = false;

    public PortalManager(PlayerPortalsPlugin plugin) {
        this.plugin = plugin;
        startParticleTask();
        startSaveTask();
    }



    public ActivePortal getPortalAtInsideBlock(Location loc) {
        return getPortalAtInsideBlock(loc.getBlock());
    }

    public ActivePortal getPortalAtInsideBlock(Block block) {
        long key = chunkKey(block.getX() >> 4, block.getZ() >> 4);
        List<ActivePortal> candidates = portalsByChunk.get(key);
        if (candidates != null) {
            for (int i = 0, size = candidates.size(); i < size; i++) {
                ActivePortal portal = candidates.get(i);
                if (portal.containsInsideBlock(block.getWorld(), block.getX(), block.getY(), block.getZ())) {
                    return portal;
                }
            }
        }
        return null;
    }

    public ActivePortal getPortalAtFrameBlock(Location loc) {
        return getPortalAtFrameBlock(loc.getBlock());
    }

    public ActivePortal getPortalAtFrameBlock(Block block) {
        long key = chunkKey(block.getX() >> 4, block.getZ() >> 4);
        List<ActivePortal> candidates = portalsByChunk.get(key);
        if (candidates != null) {
            for (int i = 0, size = candidates.size(); i < size; i++) {
                ActivePortal portal = candidates.get(i);
                if (portal.containsFrameBlock(block.getWorld(), block.getX(), block.getY(), block.getZ())) {
                    return portal;
                }
            }
        }
        return null;
    }

    public void removePortal(ActivePortal portal) {
        // Use reverse link map for O(1) check instead of streaming all portals
        boolean usedForLinking = portal.getLinkedPortal() != null
                || reverseLinks.containsKey(portal.getId());

        World world = portal.getWorld();
        if (world != null) {
            for (int x = portal.getInsideMinX(); x <= portal.getInsideMaxX(); x++) {
                for (int y = portal.getInsideMinY(); y <= portal.getInsideMaxY(); y++) {
                    for (int z = portal.getInsideMinZ(); z <= portal.getInsideMaxZ(); z++) {
                        Block b = world.getBlockAt(x, y, z);
                        if (b.getType() == portal.getConfig().getInsideMaterial()) {
                            b.setType(Material.AIR);
                        }
                    }
                }
            }
        }

        if (usedForLinking) {
            portal.setBroken(true);
        } else {
            activePortals.remove(portal);
            removeFromIndex(portal);
            // Clean up reverse links pointing to this portal
            if (portal.getLinkedPortal() != null) {
                Set<UUID> links = reverseLinks.get(portal.getLinkedPortal());
                if (links != null) {
                    links.remove(portal.getId());
                    if (links.isEmpty()) {
                        reverseLinks.remove(portal.getLinkedPortal());
                    }
                }
            }
        }
        markDirty();
    }

    public ActivePortal tryCreatePortal(Block clickedFrame, Block insideStart, PortalConfig config, Player player, List<String> failures) {
        // Find portal in X-Y plane (axis X)
        Location[] insideX = findPortalInside(insideStart, BlockFace.WEST, BlockFace.EAST, BlockFace.DOWN, BlockFace.UP, config, failures);
        if (insideX != null) {
            return activatePortal(insideX[0], insideX[1], config, "X");
        }

        // Find portal in Z-Y plane (axis Z)
        Location[] insideZ = findPortalInside(insideStart, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.DOWN, BlockFace.UP, config, failures);
        if (insideZ != null) {
            return activatePortal(insideZ[0], insideZ[1], config, "Z");
        }

        // Find portal in X-Z plane (axis Y) - ONLY if enabled in config
        if (config.isHorizontal()) {
            Location[] insideY = findPortalInside(insideStart, BlockFace.WEST, BlockFace.EAST, BlockFace.NORTH, BlockFace.SOUTH, config, failures);
            if (insideY != null) {
                return activatePortal(insideY[0], insideY[1], config, "Y");
            }
        }

        return null;
    }

    public ActivePortal generateBasicPortal(Location loc, PortalConfig config) {
        int width = config.isExitPortalEnable() && config.getExitPortalFixedWidth() > 0 ? config.getExitPortalFixedWidth() : config.getMinWidth();
        int height = config.isExitPortalEnable() && config.getExitPortalFixedHeight() > 0 ? config.getExitPortalFixedHeight() : config.getMinHeight();

        Material frameMat = config.getFrameMaterial();
        Material insideMat = config.getInsideMaterial();
        World world = loc.getWorld();

        String axis;
        Location insideMin, insideMax;
        Location frameMin, frameMax;

        if (config.isHorizontal()) {
            axis = "Y";
            Material floorMat = config.getFloorMaterial();
            for (int x = -1; x <= width; x++) {
                for (int z = -1; z <= height; z++) {
                    world.getBlockAt(loc.getBlockX() + x, loc.getBlockY() - 1, loc.getBlockZ() + z).setType(floorMat, false);
                }
            }
            for (int x = -1; x <= width; x++) {
                world.getBlockAt(loc.getBlockX() + x, loc.getBlockY(), loc.getBlockZ() - 1).setType(frameMat, false);
                world.getBlockAt(loc.getBlockX() + x, loc.getBlockY(), loc.getBlockZ() + height).setType(frameMat, false);
            }
            for (int z = 0; z < height; z++) {
                world.getBlockAt(loc.getBlockX() - 1, loc.getBlockY(), loc.getBlockZ() + z).setType(frameMat, false);
                world.getBlockAt(loc.getBlockX() + width, loc.getBlockY(), loc.getBlockZ() + z).setType(frameMat, false);
                for (int x = 0; x < width; x++) {
                    Block in = world.getBlockAt(loc.getBlockX() + x, loc.getBlockY(), loc.getBlockZ() + z);
                    in.setType(insideMat, false);
                    setBlockAxis(in, axis);
                }
            }
            
            insideMin = loc.clone();
            insideMax = loc.clone().add(width - 1, 0, height - 1);
            frameMin = loc.clone().add(-1, 0, -1);
            frameMax = loc.clone().add(width, 0, height);
            
        } else {
            axis = "X";
            for (int x = -1; x <= width; x++) {
                world.getBlockAt(loc.getBlockX() + x, loc.getBlockY() - 1, loc.getBlockZ()).setType(frameMat, false);
                world.getBlockAt(loc.getBlockX() + x, loc.getBlockY() + height, loc.getBlockZ()).setType(frameMat, false);
            }
            for (int y = 0; y < height; y++) {
                world.getBlockAt(loc.getBlockX() - 1, loc.getBlockY() + y, loc.getBlockZ()).setType(frameMat, false);
                world.getBlockAt(loc.getBlockX() + width, loc.getBlockY() + y, loc.getBlockZ()).setType(frameMat, false);
                for (int x = 0; x < width; x++) {
                    Block in = world.getBlockAt(loc.getBlockX() + x, loc.getBlockY() + y, loc.getBlockZ());
                    in.setType(insideMat, false);
                    setBlockAxis(in, axis);
                }
            }
            
            insideMin = loc.clone();
            insideMax = loc.clone().add(width - 1, height - 1, 0);
            frameMin = loc.clone().add(-1, -1, 0);
            frameMax = loc.clone().add(width, height, 0);
        }

        ActivePortal portal = new ActivePortal(UUID.randomUUID(), config, insideMin, insideMax, frameMin, frameMax, world, axis, null, false);
        registerPortal(portal);
        markDirty();
        plugin.getLogger().info("[PlayerPortals] Generated return portal for " + config.getId() + " at " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ());
        return portal;
    }

    private ActivePortal activatePortal(Location insideMin, Location insideMax, PortalConfig config, String axis) {
        World world = insideMin.getWorld();
        Location frameMin = insideMin.clone();
        Location frameMax = insideMax.clone();

        if (axis.equals("X")) {
            frameMin.add(-1, -1, 0);
            frameMax.add(1, 1, 0);
        } else if (axis.equals("Z")) {
            frameMin.add(0, -1, -1);
            frameMax.add(0, 1, 1);
        } else if (axis.equals("Y")) {
            frameMin.add(-1, 0, -1);
            frameMax.add(1, 0, 1);
        }

        ActivePortal portal = new ActivePortal(UUID.randomUUID(), config, insideMin, insideMax, frameMin, frameMax, world, axis, null, false);
        registerPortal(portal);

        for (int x = insideMin.getBlockX(); x <= insideMax.getBlockX(); x++) {
            for (int y = insideMin.getBlockY(); y <= insideMax.getBlockY(); y++) {
                for (int z = insideMin.getBlockZ(); z <= insideMax.getBlockZ(); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    block.setType(config.getInsideMaterial(), false);
                    setBlockAxis(block, axis);
                }
            }
        }
        markDirty();

        plugin.getLogger().info("[PlayerPortals] Portal setup successfully: " + config.getId() +
                " at X:" + insideMin.getBlockX() + " Y:" + insideMin.getBlockY() + " Z:" + insideMin.getBlockZ() +
                " in world " + world.getName());

        return portal;
    }

    /**
     * Registers a portal in all lookup structures (list, block maps, config index, reverse links).
     */
    private void registerPortal(ActivePortal portal) {
        activePortals.add(portal);
        addToIndex(portal);
        if (portal.getLinkedPortal() != null) {
            reverseLinks.computeIfAbsent(portal.getLinkedPortal(), k -> new HashSet<>()).add(portal.getId());
        }
    }

    private void addToIndex(ActivePortal portal) {
        portalsByConfig.computeIfAbsent(portal.getConfig().getId(), k -> new ArrayList<>()).add(portal);
        // Spatial index: add portal to every chunk it overlaps
        for (long key : portal.getChunkKeys()) {
            portalsByChunk.computeIfAbsent(key, k -> new ArrayList<>()).add(portal);
        }
    }

    private void removeFromIndex(ActivePortal portal) {
        List<ActivePortal> list = portalsByConfig.get(portal.getConfig().getId());
        if (list != null) {
            list.remove(portal);
            if (list.isEmpty()) {
                portalsByConfig.remove(portal.getConfig().getId());
            }
        }
        // Remove from spatial index
        for (long key : portal.getChunkKeys()) {
            List<ActivePortal> chunkList = portalsByChunk.get(key);
            if (chunkList != null) {
                chunkList.remove(portal);
                if (chunkList.isEmpty()) {
                    portalsByChunk.remove(key);
                }
            }
        }
    }

    /**
     * Returns all portals with the given config ID (including broken ones).
     * Much faster than iterating all portals when linking.
     */
    public List<ActivePortal> getPortalsByConfig(String configId) {
        return portalsByConfig.getOrDefault(configId, Collections.emptyList());
    }

    private Location[] findPortalInside(Block start, BlockFace dir1, BlockFace dir2, BlockFace dir3, BlockFace dir4, PortalConfig config, List<String> failures) {
        int minH = 0, maxH = 0, minV = 0, maxV = 0;
// ... (code omitted for brevity if needed, but I should provide the full implementation here)
        Material frameMat = config.getFrameMaterial();
        Material insideMat = config.getInsideMaterial();

        Block curr = start;
        while (curr.getType() != frameMat && !curr.getType().isSolid()) {
            curr = curr.getRelative(dir1);
            minH++;
            if (minH > config.getMaxWidth()) {
                failures.add("Creation failed: width exceeded maxWidth (" + config.getMaxWidth() + ") in direction " + dir1);
                return null;
            }
        }
        if (curr.getType() != frameMat) {
            failures.add("Creation failed: hit " + curr.getType() + " at edge, expected " + frameMat + " in direction " + dir1);
            return null;
        }

        curr = start;
        while (curr.getType() != frameMat && !curr.getType().isSolid()) {
            curr = curr.getRelative(dir2);
            maxH++;
            if (maxH > config.getMaxWidth()) {
                failures.add("Creation failed: width exceeded maxWidth (" + config.getMaxWidth() + ") in direction " + dir2);
                return null;
            }
        }
        if (curr.getType() != frameMat) {
            failures.add("Creation failed: hit " + curr.getType() + " at edge, expected " + frameMat + " in direction " + dir2);
            return null;
        }

        curr = start;
        while (curr.getType() != frameMat && !curr.getType().isSolid()) {
            curr = curr.getRelative(dir3);
            minV++;
            if (minV > config.getMaxHeight()) {
                failures.add("Creation failed: height exceeded maxHeight (" + config.getMaxHeight() + ") in vertical direction " + dir3);
                return null;
            }
        }
        if (curr.getType() != frameMat) {
            failures.add("Creation failed: hit " + curr.getType() + " at edge, expected " + frameMat + " in direction " + dir3);
            return null;
        }

        curr = start;
        while (curr.getType() != frameMat && !curr.getType().isSolid()) {
            curr = curr.getRelative(dir4);
            maxV++;
            if (maxV > config.getMaxHeight()) {
                failures.add("Creation failed: height exceeded maxHeight (" + config.getMaxHeight() + ") in vertical direction " + dir4);
                return null;
            }
        }
        if (curr.getType() != frameMat) {
            failures.add("Creation failed: hit " + curr.getType() + " at edge, expected " + frameMat + " in direction " + dir4);
            return null;
        }

        int width = minH + maxH - 1;
        int height = minV + maxV - 1;

        if (width < config.getMinWidth() || width > config.getMaxWidth()) {
            failures.add("Creation failed: width " + width + " is out of range [" + config.getMinWidth() + " - " + config.getMaxWidth() + "]");
            return null;
        }
        if (height < config.getMinHeight() || height > config.getMaxHeight()) {
            failures.add("Creation failed: height " + height + " is out of range [" + config.getMinHeight() + " - " + config.getMaxHeight() + "]");
            return null;
        }

        Block topLeft = start.getRelative(dir1, minH - 1).getRelative(dir4, maxV - 1);
        Block bottomRight = start.getRelative(dir2, maxH - 1).getRelative(dir3, minV - 1);
        
        for (int h = 0; h < width; h++) {
            for (int v = 0; v < height; v++) {
                Block block = topLeft.getRelative(dir2, h).getRelative(dir3, v);
                Material blockType = block.getType();
                if (blockType != Material.AIR && blockType != Material.CAVE_AIR && blockType != Material.VOID_AIR && blockType != Material.WATER && blockType != insideMat) {
                    failures.add("Creation failed: block at " + block.getX() + "," + block.getY() + "," + block.getZ() + " is " + blockType + ", expected air/water/" + insideMat);
                    return null;
                }
            }
        }

        for (int h = 0; h < width; h++) {
            if (topLeft.getRelative(dir2, h).getRelative(dir4).getType() != frameMat) {
                failures.add("Creation failed: top border at h=" + h + " is not " + frameMat);
                return null;
            }
            if (topLeft.getRelative(dir2, h).getRelative(dir3, height).getType() != frameMat) {
                failures.add("Creation failed: bottom border at h=" + h + " is not " + frameMat);
                return null;
            }
        }
        for (int v = 0; v < height; v++) {
            if (topLeft.getRelative(dir3, v).getRelative(dir1).getType() != frameMat) {
                failures.add("Creation failed: left border at v=" + v + " is not " + frameMat);
                return null;
            }
            if (topLeft.getRelative(dir3, v).getRelative(dir2, width).getType() != frameMat) {
                failures.add("Creation failed: right border at v=" + v + " is not " + frameMat);
                return null;
            }
        }

        int minX = Math.min(topLeft.getX(), bottomRight.getX());
        int minY = Math.min(topLeft.getY(), bottomRight.getY());
        int minZ = Math.min(topLeft.getZ(), bottomRight.getZ());
        int maxX = Math.max(topLeft.getX(), bottomRight.getX());
        int maxY = Math.max(topLeft.getY(), bottomRight.getY());
        int maxZ = Math.max(topLeft.getZ(), bottomRight.getZ());
        
        Location minLoc = new Location(start.getWorld(), minX, minY, minZ);
        Location maxLoc = new Location(start.getWorld(), maxX, maxY, maxZ);

        return new Location[] {minLoc, maxLoc};
    }

    public void debug(String message, Player player) {
        if (player != null && plugin.isDebugEnabled(player)) {
            plugin.getLogger().info("[PlayerPortals] " + message);
            player.sendMessage("§e[PlayerPortals] " + message);
        }
    }

    private void startParticleTask() {
        new BukkitRunnable() {
            @Override
            public void run() {
                ThreadLocalRandom random = ThreadLocalRandom.current();
                for (int i = 0, size = activePortals.size(); i < size; i++) {
                    ActivePortal portal = activePortals.get(i);
                    if (portal.isBroken()) continue;
                    if (!portal.getConfig().isEnableParticles()) continue;
                    World world = portal.getWorld();
                    if (world == null) continue;
                    // Skip portals in unloaded chunks — avoids forcing chunk loads for particles
                    if (!world.isChunkLoaded(portal.getInsideMinX() >> 4, portal.getInsideMinZ() >> 4)) continue;
                    // Use pre-cached DustOptions from PortalConfig (no allocation per tick)
                    Particle.DustOptions dustOptions = portal.getConfig().getDustOptions();
                    
                    int particleCount = (int) (portal.getVolume() * 0.2);
                    if (particleCount < 1 && random.nextDouble() < 0.2) {
                        particleCount = 1;
                    }
                    
                    int width = portal.getInsideMaxX() - portal.getInsideMinX() + 1;
                    int height = portal.getInsideMaxY() - portal.getInsideMinY() + 1;
                    int depth = portal.getInsideMaxZ() - portal.getInsideMinZ() + 1;
                    
                    for (int j = 0; j < particleCount; j++) {
                        double ax = portal.getInsideMinX() + random.nextDouble() * width;
                        double ay = portal.getInsideMinY() + random.nextDouble() * height;
                        double az = portal.getInsideMinZ() + random.nextDouble() * depth;
                        world.spawnParticle(Particle.REDSTONE, ax, ay, az, 1, 0, 0, 0, 0, dustOptions);
                    }
                }
            }
        }.runTaskTimer(plugin, 20L, 5L);
    }

    /**
     * Debounced save task — writes to disk at most once every 30 seconds.
     */
    private void startSaveTask() {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (dirty) {
                    dirty = false;
                    plugin.getDataHelper().savePortals(activePortals);
                }
            }
        }.runTaskTimer(plugin, 600L, 600L); // Every 30 seconds
    }

    /**
     * Marks portal data as needing to be saved. The actual write happens
     * on the next save-task tick (at most every 30 seconds) or on plugin disable.
     */
    public void markDirty() {
        dirty = true;
    }

    /**
     * Forces an immediate save. Called during plugin disable to ensure no data is lost.
     */
    public void forceSave() {
        if (dirty) {
            dirty = false;
            plugin.getDataHelper().savePortals(activePortals);
        }
    }

    public void loadActivePortal(ActivePortal portal) {
        activePortals.add(portal);
        addToIndex(portal);
        if (portal.getLinkedPortal() != null) {
            reverseLinks.computeIfAbsent(portal.getLinkedPortal(), k -> new HashSet<>()).add(portal.getId());
        }

        if (portal.isBroken()) return;

        World world = portal.getWorld();
        if (world != null) {
            for (int x = portal.getInsideMinX(); x <= portal.getInsideMaxX(); x++) {
                for (int y = portal.getInsideMinY(); y <= portal.getInsideMaxY(); y++) {
                    for (int z = portal.getInsideMinZ(); z <= portal.getInsideMaxZ(); z++) {
                        Block block = world.getBlockAt(x, y, z);
                        if (block.getType() != portal.getConfig().getInsideMaterial()) {
                            block.setType(portal.getConfig().getInsideMaterial(), false);
                        }
                        setBlockAxis(block, portal.getAxis());
                    }
                }
            }
        }
    }

    public void relinkConfigs(Map<String, PortalConfig> newConfigs) {
        portalsByConfig.clear();
        portalsByChunk.clear();
        List<ActivePortal> toRemove = new ArrayList<>();
        
        for (ActivePortal portal : activePortals) {
            PortalConfig newConfig = newConfigs.get(portal.getConfig().getId());
            if (newConfig != null) {
                portal.setConfig(newConfig);
                if (!newConfig.isEnabled()) {
                    toRemove.add(portal);
                } else {
                    addToIndex(portal);
                }
            } else {
                // If it's null, it means the config was deleted or missing.
                toRemove.add(portal);
            }
        }
        
        for (ActivePortal portal : toRemove) {
            removePortal(portal);
        }
    }

    public List<ActivePortal> getActivePortals() {
        return activePortals;
    }

    private void setBlockAxis(Block block, String axis) {
        BlockData data = block.getBlockData();
        if (data instanceof Orientable) {
            Orientable orientable = (Orientable) data;
            try {
                orientable.setAxis(Axis.valueOf(axis.toUpperCase()));
                block.setBlockData(orientable, false);
            } catch (IllegalArgumentException ignored) {}
        }
    }
}
