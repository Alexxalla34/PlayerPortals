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
    
    private final String axis;
    private UUID linkedPortal;
    private boolean isBroken;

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
    
    public boolean containsInsideBlock(Location loc) {
        if (!loc.getWorld().equals(this.world)) return false;
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();
        return x >= insideMin.getBlockX() && x <= insideMax.getBlockX() &&
               y >= insideMin.getBlockY() && y <= insideMax.getBlockY() &&
               z >= insideMin.getBlockZ() && z <= insideMax.getBlockZ();
    }
    
    public boolean containsFrameBlock(Location loc) {
        if (!loc.getWorld().equals(this.world)) return false;
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();
        // It's in the frame bounding box, but NOT in the inside bounding box
        boolean inOuterBounds = x >= frameMin.getBlockX() && x <= frameMax.getBlockX() &&
                                y >= frameMin.getBlockY() && y <= frameMax.getBlockY() &&
                                z >= frameMin.getBlockZ() && z <= frameMax.getBlockZ();
        
        if (!inOuterBounds) return false;
        
        boolean inInnerBounds = x >= insideMin.getBlockX() && x <= insideMax.getBlockX() &&
                                y >= insideMin.getBlockY() && y <= insideMax.getBlockY() &&
                                z >= insideMin.getBlockZ() && z <= insideMax.getBlockZ();
        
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
