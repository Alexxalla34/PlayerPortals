package com.playerportals.manager;

import com.playerportals.PlayerPortalsPlugin;
import com.playerportals.config.PortalConfig;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

public class PersistentDataHelper {

    private final PlayerPortalsPlugin plugin;
    private final File dataFile;

    public PersistentDataHelper(PlayerPortalsPlugin plugin) {
        this.plugin = plugin;
        this.dataFile = new File(plugin.getDataFolder(), "data.yml");
    }

    public void loadPortals() {
        if (!dataFile.exists()) return;
        
        YamlConfiguration data = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection portalsSection = data.getConfigurationSection("portals");
        
        if (portalsSection == null) return;

        for (String idString : portalsSection.getKeys(false)) {
            try {
                UUID id = UUID.fromString(idString);
                String configId = portalsSection.getString(idString + ".configId");
                PortalConfig config = plugin.getPortalConfigs().get(configId);
                
                if (config == null) continue; // Config removed? Skip portal

                Location insideMin = parseLocation(portalsSection.getString(idString + ".insideMin"));
                Location insideMax = parseLocation(portalsSection.getString(idString + ".insideMax"));
                Location frameMin = parseLocation(portalsSection.getString(idString + ".frameMin"));
                Location frameMax = parseLocation(portalsSection.getString(idString + ".frameMax"));
                
                if (insideMin == null || insideMax == null || frameMin == null || frameMax == null) continue;
                World world = insideMin.getWorld();
                
                UUID linkedPortal = null;
                if (portalsSection.contains(idString + ".linkedPortal")) {
                    linkedPortal = UUID.fromString(portalsSection.getString(idString + ".linkedPortal"));
                }

                String axis = portalsSection.getString(idString + ".axis", "X");
                boolean isBroken = portalsSection.getBoolean(idString + ".isBroken", false);

                ActivePortal portal = new ActivePortal(id, config, insideMin, insideMax, frameMin, frameMax, world, axis, linkedPortal, isBroken);
                plugin.getPortalManager().loadActivePortal(portal);
            } catch (Exception e) {
                plugin.getLogger().warning("Failed to load portal data for ID " + idString);
            }
        }
    }

    public void savePortals(List<ActivePortal> activePortals) {
        YamlConfiguration data = new YamlConfiguration();
        ConfigurationSection portalsSection = data.createSection("portals");

        for (ActivePortal portal : activePortals) {
            String path = portal.getId().toString() + ".";
            portalsSection.set(path + "configId", portal.getConfig().getId());
            if (portal.getLinkedPortal() != null) {
                portalsSection.set(path + "linkedPortal", portal.getLinkedPortal().toString());
            }
            portalsSection.set(path + "insideMin", formatLocation(portal.getInsideMin()));
            portalsSection.set(path + "insideMax", formatLocation(portal.getInsideMax()));
            portalsSection.set(path + "frameMin", formatLocation(portal.getFrameMin()));
            portalsSection.set(path + "frameMax", formatLocation(portal.getFrameMax()));
            
            portalsSection.set(path + "axis", portal.getAxis());
            portalsSection.set(path + "isBroken", portal.isBroken());
        }

        try {
            data.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save portals data!");
            e.printStackTrace();
        }
    }

    private Location parseLocation(String s) {
        if (s == null || s.isEmpty()) return null;
        String[] parts = s.split(",");
        if (parts.length == 4) {
            World w = Bukkit.getWorld(parts[0]);
            if (w != null) {
                return new Location(w, Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
            } else {
                plugin.getLogger().warning("[PlayerPortals] World '" + parts[0] + "' is not loaded. Portal bounding box skipped. If this world loads later, the portal will not load.");
            }
        }
        return null;
    }

    private String formatLocation(Location loc) {
        if (loc == null || loc.getWorld() == null) return "";
        return loc.getWorld().getName() + "," + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ();
    }
}
