package com.playerportals.listener;

import com.playerportals.PlayerPortalsPlugin;
import com.playerportals.manager.ActivePortal;
import com.playerportals.util.VersionHelper;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class PortalTeleportListener implements Listener {

    private final Map<UUID, Long> teleportWarmups = new HashMap<>();
    private final Map<UUID, Long> recentTeleports = new HashMap<>();
    private final Set<UUID> holdPlayers = new HashSet<>();
    private final Set<UUID> nauseaPlayers = new HashSet<>();
    private final PlayerPortalsPlugin plugin;
    private int pruneCounter = 0;

    public PortalTeleportListener(PlayerPortalsPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);

        // Cache the nausea effect once — avoids repeated reflection lookups
        final PotionEffectType nauseaType = VersionHelper.getNauseaEffect();

        // Start a task to handle teleportations
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long now = System.currentTimeMillis();

            // Periodically prune stale entries from recentTeleports (every ~30 seconds)
            pruneCounter++;
            if (pruneCounter >= 60) { // 60 iterations * 10 ticks = 600 ticks = 30 seconds
                pruneCounter = 0;
                long pruneThreshold = now - 10_000; // 10 second expiry
                recentTeleports.entrySet().removeIf(entry -> entry.getValue() < pruneThreshold);
            }

            for (Player player : Bukkit.getOnlinePlayers()) {
                if (recentTeleports.containsKey(player.getUniqueId())
                        && now - recentTeleports.get(player.getUniqueId()) < 5000) {
                    continue; // 5 second cooldown after join/teleport
                }

                Location pLoc = player.getLocation();
                ActivePortal portal = plugin.getPortalManager()
                        .getPortalAtInsideBlock(pLoc);

                if (portal != null) {
                    // VERIFY block is actually the inside material
                    if (pLoc.getBlock().getType() != portal.getConfig().getInsideMaterial()) {
                        continue;
                    }

                    if (holdPlayers.contains(player.getUniqueId())) {
                        continue; // Skip teleportation if the player logged in inside the portal
                    }

                    long startTime = teleportWarmups.computeIfAbsent(player.getUniqueId(), k -> {
                        // Apply Nausea effect + play sound once on enter
                        int ticks = portal.getConfig().getTeleportDelay() * 20;
                        if (nauseaType != null) {
                            player.addPotionEffect(new PotionEffect(nauseaType, ticks + 40, 1));
                        }
                        nauseaPlayers.add(player.getUniqueId());
                        player.playSound(player.getLocation(), Sound.BLOCK_PORTAL_TRIGGER, 0.5f, 1.0f);
                        return now;
                    });

                    long delayMillis = portal.getConfig().getTeleportDelay() * 1000L;

                    if (now - startTime >= delayMillis) {
                        teleportWarmups.remove(player.getUniqueId());
                        nauseaPlayers.remove(player.getUniqueId());
                        if (nauseaType != null) {
                            player.removePotionEffect(nauseaType);
                        }
                        recentTeleports.put(player.getUniqueId(), now); // Cooldown to avoid loops
                        teleportPlayer(player, portal);
                    }
                } else {
                    holdPlayers.remove(player.getUniqueId());
                    teleportWarmups.remove(player.getUniqueId());
                    if (nauseaPlayers.remove(player.getUniqueId())) {
                        if (nauseaType != null) {
                            player.removePotionEffect(nauseaType);
                        }
                    }
                }
            }
        }, 10L, 10L); // Check every 0.5 seconds
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        recentTeleports.put(player.getUniqueId(), System.currentTimeMillis());

        Location loc = player.getLocation();
        ActivePortal portal = plugin.getPortalManager()
                .getPortalAtInsideBlock(loc);
        if (portal != null) {
            holdPlayers.add(player.getUniqueId());
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        teleportWarmups.remove(uuid);
        recentTeleports.remove(uuid);
        holdPlayers.remove(uuid);
        nauseaPlayers.remove(uuid);
    }

    /**
     * Checks if the given location (or entity location) is inside a custom portal.
     * Used by multiple event handlers to cancel vanilla portal behavior.
     */
    private boolean isInsideCustomPortal(Location eventLoc, Location entityLoc) {
        if (plugin.getPortalManager().getPortalAtInsideBlock(eventLoc) != null) return true;
        return entityLoc != null && plugin.getPortalManager().getPortalAtInsideBlock(entityLoc) != null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerTeleport(org.bukkit.event.player.PlayerTeleportEvent event) {
        if (event.getCause() == org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.END_PORTAL ||
            event.getCause() == org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) {
            if (isInsideCustomPortal(event.getFrom(), event.getPlayer().getLocation())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerPortal(PlayerPortalEvent event) {
        if (isInsideCustomPortal(event.getFrom(), event.getPlayer().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityPortal(EntityPortalEvent event) {
        if (isInsideCustomPortal(event.getFrom(), event.getEntity().getLocation())) {
            event.setCancelled(true);
        }
    }

    /**
     * Computes the spawn location at the center of the lowest Y layer of a portal.
     * Extracted as a helper to eliminate code duplication between the existing-portal
     * and newly-generated-portal branches.
     */
    private Location getPortalSpawnLocation(ActivePortal portal, World world, Location currentLoc) {
        double sumX = 0;
        double sumZ = 0;
        double count = 0;
        double lowestY = portal.getInsideMin().getY();
        
        for (int x = portal.getInsideMin().getBlockX(); x <= portal.getInsideMax().getBlockX(); x++) {
            for (int z = portal.getInsideMin().getBlockZ(); z <= portal.getInsideMax().getBlockZ(); z++) {
                sumX += x;
                sumZ += z;
                count++;
            }
        }

        if (count > 0) {
            double yOffset = portal.getAxis().equalsIgnoreCase("Y") ? 1.0 : 0.0;
            Location spawnLoc = new Location(world, sumX / count + 0.5, lowestY + yOffset, sumZ / count + 0.5);
            spawnLoc.setYaw(currentLoc.getYaw());
            spawnLoc.setPitch(currentLoc.getPitch());
            return spawnLoc;
        }
        return null;
    }

    private Block getSafeTopBlock(World world, int x, int z) {
        Block block = world.getHighestBlockAt(x, z);
        while (true) {
            try {
                if (block.getY() <= -64) break;
                org.bukkit.Material type = block.getType();
                String name = type.name();
                
                if (!type.isSolid() && type != org.bukkit.Material.WATER && type != org.bukkit.Material.LAVA) {
                    block = world.getBlockAt(x, block.getY() - 1, z);
                    continue;
                }
                if (name.endsWith("_LEAVES") || name.endsWith("_LOG") || name.endsWith("_WOOD") 
                        || name.equals("MUSHROOM_STEM") || name.endsWith("_MUSHROOM_BLOCK")) {
                    block = world.getBlockAt(x, block.getY() - 1, z);
                    continue;
                }
                break;
            } catch (Exception e) {
                break;
            }
        }
        return block;
    }

    private void teleportPlayer(Player player, ActivePortal portal) {
        World targetWorld = Bukkit.getWorld(portal.getConfig().getTargetWorld());
        Location currentLoc = player.getLocation();

        // Bidirectional World Logic: If we are already in the target world, route back
        // to the Default Overworld
        final boolean isReturn = targetWorld != null && currentLoc.getWorld().equals(targetWorld);
        if (isReturn) {
            targetWorld = Bukkit.getWorlds().get(0);
        }

        if (targetWorld == null) {
            player.sendMessage("§cTarget world is not available. Show Admin");
            return;
        }

        int targetX = currentLoc.getBlockX();
        int targetZ = currentLoc.getBlockZ();

        final World finalTargetWorld = targetWorld;

        // Load chunk (async on Paper, sync on Spigot) via VersionHelper
        VersionHelper.getChunkAtAsync(finalTargetWorld, targetX >> 4, targetZ >> 4, plugin, () -> {
            if (!player.isOnline())
                return;

            Block topBlock = getSafeTopBlock(finalTargetWorld, targetX, targetZ);
            Location targetLoc;
            if (topBlock.getY() > -64) {
                targetLoc = topBlock.getLocation().add(0.5, 1, 0.5);
                targetLoc.setYaw(currentLoc.getYaw());
                targetLoc.setPitch(currentLoc.getPitch());
            } else {
                targetLoc = finalTargetWorld.getSpawnLocation();
            }

            // PORTAL LINKING — use indexed lookup instead of scanning all portals
            ActivePortal targetPortal = null;
            int linkDist = portal.getConfig().getLinkDistance();
            double closestDistSq = Double.MAX_VALUE;

            for (ActivePortal p : plugin.getPortalManager().getPortalsByConfig(portal.getConfig().getId())) {
                if (p.isBroken()) continue;
                if (!p.getWorld().equals(finalTargetWorld)) continue;

                double dx = Math.abs(p.getInsideMin().getX() - targetX);
                double dy = Math.abs(p.getInsideMin().getY() - currentLoc.getBlockY());
                double dz = Math.abs(p.getInsideMin().getZ() - targetZ);

                // Per-axis check: each axis must be within linkDistance
                if (dx <= linkDist && dy <= linkDist && dz <= linkDist) {
                    double distSq = dx * dx + dy * dy + dz * dz;
                    if (distSq < closestDistSq) {
                        closestDistSq = distSq;
                        targetPortal = p;
                    }
                }
            }

            if (targetPortal != null) {
                Location spawnLoc = getPortalSpawnLocation(targetPortal, finalTargetWorld, currentLoc);
                if (spawnLoc != null) {
                    targetLoc = spawnLoc;
                }
            } else {
                // No nearby portal found — generate a new return portal
                ActivePortal newP = plugin.getPortalManager()
                        .generateBasicPortal(targetLoc.getBlock().getLocation(), portal.getConfig());
                Location spawnLoc = getPortalSpawnLocation(newP, finalTargetWorld, currentLoc);
                if (spawnLoc != null) {
                    targetLoc = spawnLoc;
                }
            }

            // Play exit sound before teleporting
            player.playSound(player.getLocation(), Sound.BLOCK_PORTAL_TRAVEL, 0.5f, 1.0f);

            final Location finalTargetLoc = targetLoc;
            // Teleport (async on Paper, sync on Spigot) via VersionHelper
            VersionHelper.teleportPlayer(player, finalTargetLoc, plugin, success -> {
                if (success) {
                    player.playSound(player.getLocation(), Sound.BLOCK_PORTAL_TRAVEL, 0.5f, 1.0f);
                    if (isReturn) {
                        if (portal.getConfig().isEnableReturnTeleportMessage()) {
                            player.sendMessage("§a" + portal.getConfig().getReturnTeleportMessage());
                        }
                    } else {
                        if (portal.getConfig().isEnableTeleportMessage()) {
                            player.sendMessage("§a" + portal.getConfig().getTeleportMessage());
                        }
                    }
                } else {
                    player.sendMessage("§cTeleport failed.");
                }
            });
        });
    }
}
