package com.playerportals.commands;

import com.playerportals.PlayerPortalsPlugin;
import com.playerportals.config.PortalConfig;
import com.playerportals.manager.ActivePortal;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class PortalCommand implements CommandExecutor, TabCompleter {

    private final PlayerPortalsPlugin plugin;
    // Short friendly names displayed in tab completion
    private final List<String> EDITABLE_PROPERTIES = Arrays.asList(
            "Enable", "Disable", "DisplayName", "FrameMaterial", "InsideMaterial",
            "LighterMaterial", "EnableParticles", "ParticlesColor",
            "MinimumWidth", "MinimumHeight", "MaximumWidth",
            "MaximumHeight", "Horizontal", "FloorMaterial",
            "ExitPortalEnable", "ExitPortalFixedWidth", "ExitPortalFixedHeight",
            "TeleportDelay", "LinkDistance", "TeleportMessage",
            "EnableTeleportMessage", "ReturnTeleportMessage",
            "EnableReturnTeleportMessage", "WorldFileName"
    );

    /**
     * Maps the short friendly property name to the actual YAML path in the config file.
     */
    private String toYamlPath(String shortName) {
        switch (shortName) {
            case "Enable": return "Enable";
            case "DisplayName": return "DisplayName";
            case "FrameMaterial": return "Portal.Frame.Material";
            case "InsideMaterial": return "Portal.InsideMaterial";
            case "LighterMaterial": return "Portal.LighterMaterial";
            case "EnableParticles": return "Portal.EnableParticles";
            case "ParticlesColor": return "Portal.ParticlesColor";
            case "MinimumWidth": return "Portal.MinimumWidth";
            case "MinimumHeight": return "Portal.MinimumHeight";
            case "MaximumWidth": return "Portal.MaximumWidth";
            case "MaximumHeight": return "Portal.MaximumHeight";
            case "Horizontal": return "Portal.Horizontal";
            case "FloorMaterial": return "Portal.FloorMaterial";
            case "ExitPortalEnable": return "Options.ExitPortal.Enable";
            case "ExitPortalFixedWidth": return "Options.ExitPortal.FixedWidth";
            case "ExitPortalFixedHeight": return "Options.ExitPortal.FixedHeight";
            case "TeleportDelay": return "Options.TeleportDelay";
            case "LinkDistance": return "Options.LinkDistance";
            case "TeleportMessage": return "Options.TeleportMessage";
            case "EnableTeleportMessage": return "Options.EnableTeleportMessage";
            case "ReturnTeleportMessage": return "Options.ReturnTeleportMessage";
            case "EnableReturnTeleportMessage": return "Options.EnableReturnTeleportMessage";
            case "WorldFileName": return "World.Name";
            default: return shortName;
        }
    }

    /**
     * Returns true for boolean properties that take Enable/Disable as a 4th arg.
     * Note: "Enable" and "Disable" themselves are direct toggle commands (no 4th arg).
     */
    private boolean isBooleanProperty(String shortName) {
        switch (shortName) {
            case "EnableParticles":
            case "Horizontal":
            case "ExitPortalEnable":
            case "EnableTeleportMessage":
            case "EnableReturnTeleportMessage":
                return true;
            default:
                return false;
        }
    }

    public PortalCommand(PlayerPortalsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("playerportals.admin")) {
            sender.sendMessage("§cYou do not have permission to use this command.");
            return true;
        }

        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }

        String subCommand = args[0].toLowerCase();
        
        if (subCommand.equals("reload")) {
            plugin.reloadPortals();
            sender.sendMessage("§a[PlayerPortals] Successfully reloaded portals config files!");
            return true;
        } else if (subCommand.equals("debug")) {
            if (sender instanceof org.bukkit.entity.Player) {
                plugin.toggleDebug((org.bukkit.entity.Player) sender);
            } else {
                sender.sendMessage("§cYou must be a player.");
            }
            return true;
        } else if (subCommand.equals("list")) {
            sender.sendMessage("§e--- Portals List ---");
            if (plugin.getPortalConfigs().isEmpty()) {
                sender.sendMessage("§7No portals loaded.");
            } else {
                for (PortalConfig portalConfig : plugin.getPortalConfigs().values()) {
                    String color = portalConfig.isEnabled() ? "§a" : "§c";
                    String status = portalConfig.isEnabled() ? "Enabled" : "Disabled";
                    sender.sendMessage("§7- " + color + portalConfig.getId() + " §8- " + color + status);
                }
            }
            return true;
        } else if (subCommand.equals("create")) {
            if (args.length < 2) {
                sender.sendMessage("§cUsage: /portals create <name>");
                return true;
            }
            String name = args[1];
            File targetFile = new File(plugin.getDataFolder(), "Portals/" + name + ".yml");
            if (targetFile.exists()) {
                sender.sendMessage("§cPortal config '" + name + "' already exists!");
                return true;
            }
            try {
                targetFile.getParentFile().mkdirs();
                InputStream in = plugin.getResource("Portals/README.yml");
                if (in == null) {
                    sender.sendMessage("§cDefault template not found. Cannot create.");
                    return true;
                }
                Files.copy(in, targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                
                // Set default Enable to true and change DisplayName
                YamlConfiguration config = YamlConfiguration.loadConfiguration(targetFile);
                config.set("Enable", true);
                config.set("DisplayName", name);
                config.save(targetFile);
                
                plugin.reloadPortals();
                sender.sendMessage("§aSuccessfully created portal layout for '" + name + "'!");
            } catch (IOException e) {
                sender.sendMessage("§cFailed to create file: " + e.getMessage());
                e.printStackTrace();
            }
            return true;
        } else if (subCommand.equals("delete")) {
            if (args.length < 2) {
                sender.sendMessage("§cUsage: /portals delete <name> [confirm]");
                return true;
            }
            String name = args[1];
            if (!plugin.getPortalConfigs().containsKey(name)) {
                sender.sendMessage("§cPortal '" + name + "' does not exist.");
                return true;
            }
            
            if (args.length < 3 || !args[2].equalsIgnoreCase("confirm")) {
                sender.sendMessage("§eAre you sure you want to delete '" + name + "'? This will completely break all active portals.");
                sender.sendMessage("§cType §e/portals delete " + name + " confirm §cto proceed.");
                return true;
            }
            
            // Break all matching portals
            List<ActivePortal> toRemove = new ArrayList<>();
            for (ActivePortal ap : plugin.getPortalManager().getActivePortals()) {
                if (ap.getConfig().getId().equalsIgnoreCase(name)) {
                    toRemove.add(ap);
                }
            }
            for (ActivePortal ap : toRemove) {
                plugin.getPortalManager().removePortal(ap);
            }
            
            // Delete file
            File targetFile = new File(plugin.getDataFolder(), "Portals/" + name + ".yml");
            if (targetFile.exists()) {
                targetFile.delete();
            }
            
            plugin.reloadPortals();
            sender.sendMessage("§aDeleted portal '" + name + "' and its " + toRemove.size() + " active instances.");
            return true;
        } else if (subCommand.equals("edit")) {
            // Boolean properties don't need a value arg (Enable/Disable toggle)
            String name = args.length >= 2 ? args[1] : null;
            String property = args.length >= 3 ? args[2] : null;
            
            if (name == null || property == null) {
                sender.sendMessage("§cUsage: /portals edit <name> <property> [value]");
                return true;
            }
            
            // Match property name (case-insensitive)
            boolean matchedProp = false;
            for (String p : EDITABLE_PROPERTIES) {
                if (p.equalsIgnoreCase(property)) {
                    property = p; // Match capitalization
                    matchedProp = true;
                    break;
                }
            }
            if (!matchedProp) {
                sender.sendMessage("§cInvalid property. Use tab completion.");
                return true;
            }
            
            File targetFile = new File(plugin.getDataFolder(), "Portals/" + name + ".yml");
            if (!targetFile.exists()) {
                sender.sendMessage("§cPortal '" + name + "' does not exist.");
                return true;
            }
            
            // Handle Enable/Disable as direct toggle commands (no value arg needed)
            if (property.equals("Enable") || property.equals("Disable")) {
                boolean boolValue = property.equals("Enable");
                try {
                    YamlConfiguration config = YamlConfiguration.loadConfiguration(targetFile);
                    config.set("Enable", boolValue);
                    config.save(targetFile);
                    plugin.reloadPortals();
                    sender.sendMessage("§a[PlayerPortals] Portal '" + name + "' is now " + (boolValue ? "Enabled" : "Disabled") + ".");
                } catch (Exception e) {
                    sender.sendMessage("§cFailed to save: " + e.getMessage());
                }
                return true;
            }
            
            // Handle boolean properties with Enable/Disable values
            if (isBooleanProperty(property)) {
                if (args.length < 4) {
                    sender.sendMessage("§cUsage: /portals edit <name> " + property + " Enable/Disable");
                    return true;
                }
                String toggle = args[3].toLowerCase();
                boolean boolValue;
                if (toggle.equals("enable")) {
                    boolValue = true;
                } else if (toggle.equals("disable")) {
                    boolValue = false;
                } else {
                    sender.sendMessage("§cValue must be 'Enable' or 'Disable'.");
                    return true;
                }
                try {
                    String yamlPath = toYamlPath(property);
                    YamlConfiguration config = YamlConfiguration.loadConfiguration(targetFile);
                    config.set(yamlPath, boolValue);
                    config.save(targetFile);
                    plugin.reloadPortals();
                    sender.sendMessage("§a[PlayerPortals] Updated " + property + " to " + (boolValue ? "Enabled" : "Disabled") + " for '" + name + "'");
                } catch (Exception e) {
                    sender.sendMessage("§cFailed to save: " + e.getMessage());
                }
                return true;
            }
            
            if (args.length < 4) {
                sender.sendMessage("§cUsage: /portals edit <name> <property> <value>");
                return true;
            }
            String valueStr = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
            
            // Handle DisplayName — rename the portal file
            if (property.equals("DisplayName")) {
                try {
                    String newName = valueStr;
                    YamlConfiguration config = YamlConfiguration.loadConfiguration(targetFile);
                    config.set("DisplayName", newName);
                    config.save(targetFile);
                    
                    // Rename the file itself
                    File newFile = new File(plugin.getDataFolder(), "Portals/" + newName + ".yml");
                    if (newFile.exists() && !newFile.getName().equals(targetFile.getName())) {
                        sender.sendMessage("§cA portal with the name '" + newName + "' already exists!");
                        return true;
                    }
                    
                    // Break all active portals of the old name
                    List<ActivePortal> toRemove = new ArrayList<>();
                    for (ActivePortal ap : plugin.getPortalManager().getActivePortals()) {
                        if (ap.getConfig().getId().equalsIgnoreCase(name)) {
                            toRemove.add(ap);
                        }
                    }
                    for (ActivePortal ap : toRemove) {
                        plugin.getPortalManager().removePortal(ap);
                    }
                    
                    targetFile.renameTo(newFile);
                    plugin.reloadPortals();
                    sender.sendMessage("§a[PlayerPortals] Renamed portal '" + name + "' to '" + newName + "'");
                } catch (Exception e) {
                    sender.sendMessage("§cFailed to rename: " + e.getMessage());
                }
                return true;
            }
            
            try {
                String yamlPath = toYamlPath(property);
                YamlConfiguration config = YamlConfiguration.loadConfiguration(targetFile);
                setValue(config, yamlPath, valueStr);
                config.save(targetFile);
                plugin.reloadPortals();
                sender.sendMessage("§a[PlayerPortals] Updated " + property + " to " + valueStr + " for '" + name + "'");
            } catch (IllegalArgumentException e) {
                sender.sendMessage("§cInvalid value: " + e.getMessage());
            } catch (Exception e) {
                sender.sendMessage("§cFailed to save: " + e.getMessage());
            }
            return true;
        }
        
        sendUsage(sender);
        return true;
    }

    /**
     * Sets a non-boolean property value in the config. Property is the full YAML path.
     * Booleans are handled separately before this method is called.
     */
    private void setValue(YamlConfiguration config, String yamlPath, String valueStr) throws IllegalArgumentException {
        String pLower = yamlPath.toLowerCase();
        // Integer check
        if (pLower.contains("width") || pLower.contains("height") ||
            pLower.equals("options.teleportdelay") || pLower.equals("options.linkdistance")) {
            config.set(yamlPath, Integer.parseInt(valueStr));
            return;
        }
        // Material check
        if (pLower.endsWith("material")) {
            Material mat = Material.matchMaterial(valueStr);
            if (mat == null) throw new IllegalArgumentException("Unknown material: " + valueStr);
            config.set(yamlPath, mat.name());
            return;
        }
        
        // ParticlesColor: accept "R G B" (space-separated) or "R;G;B" (semicolon-separated)
        if (pLower.equals("portal.particlescolor")) {
            String normalized;
            if (valueStr.contains(";")) {
                normalized = valueStr;
            } else {
                // Convert space-separated to semicolon-separated
                normalized = valueStr.replace(" ", ";");
            }
            String[] rgb = normalized.split(";");
            if (rgb.length != 3) {
                throw new IllegalArgumentException("Color must be 3 values (R;G;B or R G B), e.g. 72;175;254 or 72 175 254");
            }
            for (String component : rgb) {
                int val = Integer.parseInt(component.trim());
                if (val < 0 || val > 255) {
                    throw new IllegalArgumentException("Color values must be between 0 and 255.");
                }
            }
            config.set(yamlPath, rgb[0].trim() + ";" + rgb[1].trim() + ";" + rgb[2].trim());
            return;
        }
        
        // Default String (including messages, world name)
        config.set(yamlPath, valueStr);
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage("§eUsage: /portals <reload|debug|list|create|edit|delete>");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();
        if (!sender.hasPermission("playerportals.admin")) return completions;

        if (args.length == 1) {
            String partial = args[0].toLowerCase();
            for (String sub : Arrays.asList("reload", "debug", "list", "create", "delete", "edit")) {
                if (sub.startsWith(partial)) completions.add(sub);
            }
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase();
            if (sub.equals("delete") || sub.equals("edit")) {
                String partial = args[1].toLowerCase();
                for (String name : plugin.getPortalConfigs().keySet()) {
                    if (name.toLowerCase().startsWith(partial)) completions.add(name);
                }
            }
        } else if (args.length == 3) {
            String sub = args[0].toLowerCase();
            if (sub.equals("delete")) {
                if ("confirm".startsWith(args[2].toLowerCase())) completions.add("confirm");
            } else if (sub.equals("edit")) {
                String partial = args[2].toLowerCase();
                for (String prop : EDITABLE_PROPERTIES) {
                    if (prop.toLowerCase().startsWith(partial)) completions.add(prop);
                }
            }
        } else if (args.length == 4) {
            String sub = args[0].toLowerCase();
            if (sub.equals("edit")) {
                // Match the typed property to a known one
                String matchedProp = null;
                for (String p : EDITABLE_PROPERTIES) {
                    if (p.equalsIgnoreCase(args[2])) {
                        matchedProp = p;
                        break;
                    }
                }
                if (matchedProp != null && isBooleanProperty(matchedProp)) {
                    String partial = args[3].toLowerCase();
                    if ("enable".startsWith(partial)) completions.add("Enable");
                    if ("disable".startsWith(partial)) completions.add("Disable");
                }
            }
        }
        return completions;
    }
}
