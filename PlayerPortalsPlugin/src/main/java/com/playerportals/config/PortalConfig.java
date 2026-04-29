package com.playerportals.config;

import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.logging.Logger;

public class PortalConfig {

    private final String id;
    private final String displayName;
    private final Material frameMaterial;
    private final Material insideMaterial;
    private final Material lighterMaterial;
    private final Material floorMaterial;
    
    private final int particleR;
    private final int particleG;
    private final int particleB;
    // Pre-cached DustOptions — avoids allocating a new object every particle tick
    private final Particle.DustOptions dustOptions;

    private final int minWidth;
    private final int minHeight;
    private final int maxWidth;
    private final int maxHeight;
    private final boolean horizontal;
    private final boolean enabled;

    private final boolean enableParticles;
    private final int teleportDelay;
    private final String targetWorld;
    private final int linkDistance;
    private final String teleportMessage;
    private final boolean enableTeleportMessage;
    private final String returnTeleportMessage;
    private final boolean enableReturnTeleportMessage;
    
    private final String permission;

    private final boolean exitPortalEnable;
    private final int exitPortalFixedWidth;
    private final int exitPortalFixedHeight;

    public PortalConfig(File file, Logger logger) {
        this.id = file.getName().replace(".yml", "");
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        
        this.enabled = config.getBoolean("Enable", true);
        this.displayName = config.getString("DisplayName", id);
        
        String frameMatStr = config.getString("Portal.Frame.Material", "GLOWSTONE").toUpperCase();
        this.frameMaterial = parseMaterial(frameMatStr, Material.GLOWSTONE, logger);
        
        String insideMatStr = config.getString("Portal.InsideMaterial", "WATER").toUpperCase();
        this.insideMaterial = parseMaterial(insideMatStr, Material.WATER, logger);
        
        String lighterMatStr = config.getString("Portal.LighterMaterial", "WATER_BUCKET").toUpperCase();
        this.lighterMaterial = parseMaterial(lighterMatStr, Material.WATER_BUCKET, logger);
        
        String floorMatStr = config.getString("Portal.FloorMaterial", frameMatStr).toUpperCase();
        this.floorMaterial = parseMaterial(floorMatStr, this.frameMaterial, logger);

        String colorStr = config.getString("Portal.ParticlesColor", "72;175;254");
        String[] rgb = colorStr.split(";");
        int r = 72, g = 175, b = 254;
        if (rgb.length == 3) {
            try {
                r = Integer.parseInt(rgb[0]);
                g = Integer.parseInt(rgb[1]);
                b = Integer.parseInt(rgb[2]);
            } catch (NumberFormatException ignored) {}
        }
        this.particleR = r;
        this.particleG = g;
        this.particleB = b;
        this.dustOptions = new Particle.DustOptions(Color.fromRGB(r, g, b), 1.0f);

        this.minWidth = config.getInt("Portal.MinimumWidth", 2);
        this.minHeight = config.getInt("Portal.MinimumHeight", 3);
        this.maxWidth = config.getInt("Portal.MaximumWidth", 14);
        this.maxHeight = config.getInt("Portal.MaximumHeight", 15);
        this.horizontal = config.getBoolean("Portal.Horizontal", false);

        this.enableParticles = config.getBoolean("Portal.EnableParticles", true);
        this.teleportDelay = config.getInt("Options.TeleportDelay", 4);
        this.linkDistance = config.getInt("Options.LinkDistance", 100);
        this.teleportMessage = config.getString("Options.TeleportMessage", "Teleported to " + this.displayName + "!");
        this.enableTeleportMessage = config.getBoolean("Options.EnableTeleportMessage", true);
        this.returnTeleportMessage = config.getString("Options.ReturnTeleportMessage", "Teleported to Overworld!");
        this.enableReturnTeleportMessage = config.getBoolean("Options.EnableReturnTeleportMessage", this.enableTeleportMessage);
        
        this.permission = config.getString("Options.Permission", "");
        
        this.exitPortalEnable = config.getBoolean("Options.ExitPortal.Enable", false);
        this.exitPortalFixedWidth = config.getInt("Options.ExitPortal.FixedWidth", 4);
        this.exitPortalFixedHeight = config.getInt("Options.ExitPortal.FixedHeight", 5);

        this.targetWorld = config.getString("World.Name", "world_nether");
    }

    private Material parseMaterial(String name, Material def, Logger logger) {
        Material mat = Material.matchMaterial(name);
        if (mat == null) {
            logger.warning("Could not match material: " + name + " for portal " + id + ". Using default: " + def.name());
            return def;
        }
        return mat;
    }

    public String getId() { return id; }
    public String getDisplayName() { return displayName; }
    public Material getFrameMaterial() { return frameMaterial; }
    public Material getInsideMaterial() { return insideMaterial; }
    public Material getLighterMaterial() { return lighterMaterial; }
    public Material getFloorMaterial() { return floorMaterial; }
    public int getParticleR() { return particleR; }
    public int getParticleG() { return particleG; }
    public int getParticleB() { return particleB; }
    public Particle.DustOptions getDustOptions() { return dustOptions; }
    public int getMinWidth() { return minWidth; }
    public int getMinHeight() { return minHeight; }
    public int getMaxWidth() { return maxWidth; }
    public int getMaxHeight() { return maxHeight; }
    public boolean isHorizontal() { return horizontal; }
    public boolean isEnabled() { return enabled; }
    public boolean isEnableParticles() { return enableParticles; }
    public int getTeleportDelay() { return teleportDelay; }
    public String getTargetWorld() { return targetWorld; }
    public int getLinkDistance() { return linkDistance; }
    public String getTeleportMessage() { return teleportMessage; }
    public boolean isEnableTeleportMessage() { return enableTeleportMessage; }
    public String getReturnTeleportMessage() { return returnTeleportMessage; }
    public boolean isEnableReturnTeleportMessage() { return enableReturnTeleportMessage; }
    public boolean isExitPortalEnable() { return exitPortalEnable; }
    public int getExitPortalFixedWidth() { return exitPortalFixedWidth; }
    public int getExitPortalFixedHeight() { return exitPortalFixedHeight; }
    public String getPermission() { return permission; }
}
