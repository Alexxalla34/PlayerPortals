package com.playerportals;

import com.playerportals.commands.PortalCommand;
import com.playerportals.config.PortalConfig;
import com.playerportals.listener.PortalCreationListener;
import com.playerportals.listener.PortalPhysicsListener;
import com.playerportals.listener.PortalTeleportListener;
import com.playerportals.manager.PersistentDataHelper;
import com.playerportals.manager.PortalManager;
import com.playerportals.util.VersionHelper;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class PlayerPortalsPlugin extends JavaPlugin {

    private final Map<String, PortalConfig> portalConfigs = new HashMap<>();
    private final Map<Material, List<PortalConfig>> lighterCache = new HashMap<>();
    private final Set<UUID> debugPlayers = new HashSet<>();
    private PortalManager portalManager;
    private PersistentDataHelper dataHelper;

    @Override
    public void onEnable() {
        getLogger().info("[PlayerPortals] Loading plugin...");
        
        // Probe the runtime server for version-dependent APIs (Paper vs Spigot, 1.13 vs 1.20+)
        VersionHelper.init(this);
        
        if (Bukkit.getPluginManager().getPlugin("Multiverse-Core") != null) {
            getLogger().info("[PlayerPortals] Multiverse-Core found. World handling will be aware of its presence.");
        } else {
            getLogger().info("[PlayerPortals] Multiverse-Core NOT found. The plugin will continue to function using standard Bukkit worlds.");
        }

        // Load configurations
        loadConfigs();
        registerDynamicPermissions();
        
        portalManager = new PortalManager(this);
        dataHelper = new PersistentDataHelper(this);

        // Load persistent active portals data
        dataHelper.loadPortals();

        // Register Listeners
        Bukkit.getPluginManager().registerEvents(new PortalCreationListener(this), this);
        Bukkit.getPluginManager().registerEvents(new PortalPhysicsListener(this), this);
        new PortalTeleportListener(this);

        // Register Commands — single instance for both executor and tab completer
        PortalCommand portalCommand = new PortalCommand(this);
        getCommand("portals").setExecutor(portalCommand);
        getCommand("portals").setTabCompleter(portalCommand);
        
        getLogger().info("[PlayerPortals] Plugin fully enabled. Loaded " + portalConfigs.size() + " custom portal configurations.");
    }

    @Override
    public void onDisable() {
        // Force-save any pending dirty data before shutdown
        if (portalManager != null) {
            portalManager.forceSave();
        }
        // Also do a final explicit save to capture any edge cases
        if (dataHelper != null && portalManager != null) {
            dataHelper.savePortals(portalManager.getActivePortals());
        }
        getLogger().info("PlayerPortals plugin disabled.");
    }

    public PortalManager getPortalManager() {
        return portalManager;
    }

    public PersistentDataHelper getDataHelper() {
        return dataHelper;
    }

    public void reloadPortals() {
        loadConfigs();
        registerDynamicPermissions();
        // Re-link active portals to the updated PortalConfig objects
        if (portalManager != null) {
            portalManager.relinkConfigs(portalConfigs);
        }
    }

    private void loadConfigs() {
        portalConfigs.clear();
        lighterCache.clear();
        File portalsDir = new File(getDataFolder(), "Portals");
        if (!portalsDir.exists()) {
            portalsDir.mkdirs();
            // Save default templates and README
            saveResource("Portals/README.yml", false);
            saveResource("Portals/Aether.yml", false);
            saveResource("Portals/Iceworld.yml", false);
            saveResource("Portals/Nether2.yml", false);
            saveResource("Portals/Twilight.yml", false);
        }

        // Filter out README.yml to avoid loading it as a portal config
        File[] files = portalsDir.listFiles((d, name) ->
                name.endsWith(".yml") && !name.equalsIgnoreCase("README.yml"));
        if (files != null) {
            for (File file : files) {
                try {
                    PortalConfig config = new PortalConfig(file, getLogger());
                    portalConfigs.put(config.getId(), config);
                    lighterCache.computeIfAbsent(config.getLighterMaterial(), k -> new ArrayList<>()).add(config);
                    getLogger().info("[PlayerPortals] Successfully loaded portal config: " + config.getId());
                } catch (Exception e) {
                    getLogger().severe("Failed to load portal config: " + file.getName());
                    e.printStackTrace();
                }
            }
        }
    }

    /**
     * Dynamically registers a playerportals.light.&lt;id&gt; child permission for every loaded portal config.
     * This ensures that whenever a portal is created, renamed, or deleted and configs are reloaded,
     * the permission tree is automatically updated without needing to edit plugin.yml.
     */
    private void registerDynamicPermissions() {
        org.bukkit.plugin.PluginManager pm = Bukkit.getPluginManager();

        // Remove existing wildcard permission so we can re-register it with updated children
        Permission existing = pm.getPermission("playerportals.light.*");
        if (existing != null) {
            pm.removePermission(existing);
        }

        // Remove any previously registered individual light permissions
        for (Permission perm : new ArrayList<>(pm.getPermissions())) {
            if (perm.getName().startsWith("playerportals.light.") && !perm.getName().equals("playerportals.light.*")) {
                pm.removePermission(perm);
            }
        }

        // Build children map from all loaded portal configs
        Map<String, Boolean> children = new HashMap<>();
        for (String id : portalConfigs.keySet()) {
            String childPerm = "playerportals.light." + id;
            children.put(childPerm, true);

            // Register individual child permission if it doesn't exist
            if (pm.getPermission(childPerm) == null) {
                pm.addPermission(new Permission(childPerm, "Allows lighting the " + id + " portal", PermissionDefault.TRUE));
            }
        }

        // Re-register the wildcard with all current children
        Permission wildcard = new Permission("playerportals.light.*", "Allows lighting all portals", PermissionDefault.TRUE, children);
        pm.addPermission(wildcard);

        getLogger().info("[PlayerPortals] Registered light permissions for " + children.size() + " portal(s).");
    }

    public Map<String, PortalConfig> getPortalConfigs() {
        return portalConfigs;
    }

    public List<PortalConfig> getConfigsForLighter(Material lighter) {
        return lighterCache.getOrDefault(lighter, java.util.Collections.emptyList());
    }

    public void toggleDebug(Player player) {
        if (debugPlayers.contains(player.getUniqueId())) {
            debugPlayers.remove(player.getUniqueId());
            player.sendMessage("§c[PlayerPortals] Debug mode DISABLED.");
        } else {
            debugPlayers.add(player.getUniqueId());
            player.sendMessage("§a[PlayerPortals] Debug mode ENABLED.");
        }
    }

    public boolean isDebugEnabled(Player player) {
        return debugPlayers.contains(player.getUniqueId());
    }
}
