package com.playerportals.manager;

import com.playerportals.config.PortalConfig;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.UUID;

public class ActivePortal {

    private final UUID id;
    private PortalConfig config; // Non-final to allow re-linking after config reload
    
    // Bounds defining the portal instead of Sets of locations
    private final Location insideMin;
    private final Location insideMax;
    private final Location frameMin;
    private final Location frameMax;
    private final World world;
    
    // Pre-cached int coords — avoids repeated Location.getBlockX/Y/Z() (each does Math.floor + cast)
    private final int insideMinX, insideMinY, insideMinZ;
    private final int insideMaxX, insideMaxY, insideMaxZ;
    private final int frameMinX, frameMinY, frameMinZ;
    private final int frameMaxX, frameMaxY, frameMaxZ;
    
    // Pre-computed chunk keys for spatial indexing
    private final long[] chunkKeys;
    
    // Pre-computed spawn location (center of lowest Y layer)
    private Location cachedSpawnCenter;
    
    private final String axis;
    private UUID linkedPortal;
    private boolean isBroken;
    private final int volume;

    public ActivePortal(UUID id, PortalConfig config, Location insideMin, Location insideMax, Location frameMin, Location frameMax, World world, String axis, UUID linkedPortal, boolean isBroken) {
        this.id = id;
        this.config = config;
        this.insideMin = insideMin;
        this.insideMax = insideMax;
        this.frameMin = frameMin;
        this.frameMax = frameMax;
        this.world = world;
        this.axis = axis;
        this.linkedPortal = linkedPortal;
        this.isBroken = isBroken;
        
        // Cache int coords
        this.insideMinX = insideMin.getBlockX();
        this.insideMinY = insideMin.getBlockY();
        this.insideMinZ = insideMin.getBlockZ();
        this.insideMaxX = insideMax.getBlockX();
        this.insideMaxY = insideMax.getBlockY();
        this.insideMaxZ = insideMax.getBlockZ();
        this.frameMinX = frameMin.getBlockX();
        this.frameMinY = frameMin.getBlockY();
        this.frameMinZ = frameMin.getBlockZ();
        this.frameMaxX = frameMax.getBlockX();
        this.frameMaxY = frameMax.getBlockY();
        this.frameMaxZ = frameMax.getBlockZ();
        
        this.volume = (insideMaxX - insideMinX + 1) * (insideMaxY - insideMinY + 1) * (insideMaxZ - insideMinZ + 1);
        
        // Compute chunk keys for all chunks this portal spans
        int minChunkX = insideMinX >> 4;
        int maxChunkX = insideMaxX >> 4;
        int minChunkZ = insideMinZ >> 4;
        int maxChunkZ = insideMaxZ >> 4;
        int count = (maxChunkX - minChunkX + 1) * (maxChunkZ - minChunkZ + 1);
        this.chunkKeys = new long[count];
        int idx = 0;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                chunkKeys[idx++] = chunkKey(cx, cz);
            }
        }
        
        // Pre-compute spawn center
        computeSpawnCenter();
    }
    
    /**
     * Packs chunk X/Z into a single long key for HashMap lookups.
     */
    public static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }
    
    /**
     * Pre-computes the center of the lowest Y layer for teleport spawn.
     */
    private void computeSpawnCenter() {
        double sumX = 0;
        double sumZ = 0;
        int count = 0;
        for (int x = insideMinX; x <= insideMaxX; x++) {
            for (int z = insideMinZ; z <= insideMaxZ; z++) {
                sumX += x;
                sumZ += z;
                count++;
            }
        }
        if (count > 0) {
            double yOffset = axis.equalsIgnoreCase("Y") ? 1.0 : 0.0;
            cachedSpawnCenter = new Location(world, sumX / count + 0.5, insideMinY + yOffset, sumZ / count + 0.5);
        }
    }

    public UUID getId() {
        return id;
    }

    public PortalConfig getConfig() {
        return config;
    }

    /**
     * Updates the config reference. Used after a config reload to ensure
     * active portals point to the latest PortalConfig objects.
     */
    public void setConfig(PortalConfig config) {
        this.config = config;
    }

    public Location getInsideMin() {
        return insideMin;
    }

    public Location getInsideMax() {
        return insideMax;
    }

    public Location getFrameMin() {
        return frameMin;
    }

    public Location getFrameMax() {
        return frameMax;
    }

    public World getWorld() {
        return world;
    }

    public String getAxis() {
        return axis;
    }
    
    // Cached coordinate accessors for hot-path usage
    public int getInsideMinX() { return insideMinX; }
    public int getInsideMinY() { return insideMinY; }
    public int getInsideMinZ() { return insideMinZ; }
    public int getInsideMaxX() { return insideMaxX; }
    public int getInsideMaxY() { return insideMaxY; }
    public int getInsideMaxZ() { return insideMaxZ; }
    
    public int getVolume() { return volume; }
    
    /**
     * Returns all chunk keys this portal spans (for spatial index).
     */
    public long[] getChunkKeys() {
        return chunkKeys;
    }
    
    /**
     * Returns the pre-computed spawn center location (center of lowest Y layer).
     * Caller should clone and set yaw/pitch before using for teleport.
     */
    public Location getCachedSpawnCenter() {
        return cachedSpawnCenter;
    }
    
    public boolean containsInsideBlock(Location loc) {
        if (!loc.getWorld().equals(this.world)) return false;
        return containsInsideBlock(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }
    
    public boolean containsInsideBlock(World w, int x, int y, int z) {
        if (!w.equals(this.world)) return false;
        return x >= insideMinX && x <= insideMaxX &&
               y >= insideMinY && y <= insideMaxY &&
               z >= insideMinZ && z <= insideMaxZ;
    }
    
    public boolean containsFrameBlock(Location loc) {
        if (!loc.getWorld().equals(this.world)) return false;
        return containsFrameBlock(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }
    
    public boolean containsFrameBlock(World w, int x, int y, int z) {
        if (!w.equals(this.world)) return false;
        
        boolean inOuterBounds = x >= frameMinX && x <= frameMaxX &&
                                y >= frameMinY && y <= frameMaxY &&
                                z >= frameMinZ && z <= frameMaxZ;
        
        if (!inOuterBounds) return false;
        
        boolean inInnerBounds = x >= insideMinX && x <= insideMaxX &&
                                y >= insideMinY && y <= insideMaxY &&
                                z >= insideMinZ && z <= insideMaxZ;
        
        return !inInnerBounds;
    }
    
    public UUID getLinkedPortal() {
        return linkedPortal;
    }
    
    public void setLinkedPortal(UUID linkedPortal) {
        this.linkedPortal = linkedPortal;
    }

    public boolean isBroken() {
        return isBroken;
    }

    public void setBroken(boolean broken) {
        isBroken = broken;
    }
}
