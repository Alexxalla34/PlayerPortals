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
    private final Set<UUID> holdEntities = new HashSet<>();
    private final Set<UUID> nauseaPlayers = new HashSet<>();
    private final Set<UUID> forcedEjects = new HashSet<>();
    private final Set<UUID> teleportingEntities = new HashSet<>();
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
                UUID playerId = player.getUniqueId();

                long lastTp = recentTeleports.getOrDefault(playerId, 0L);
                if (now - lastTp < 5000) {
                    continue; // 5 second cooldown after join/teleport
                }

                org.bukkit.entity.Entity vehicle = player.getVehicle();
                Location pLoc = vehicle != null ? vehicle.getLocation() : player.getLocation();
                
                ActivePortal portal = plugin.getPortalManager()
                        .getPortalAtInsideBlock(pLoc);

                if (portal != null) {
                    // VERIFY block is actually the inside material
                    if (pLoc.getBlock().getType() != portal.getConfig().getInsideMaterial()) {
                        continue;
                    }
                    
                    String perm = portal.getConfig().getPermission();
                    if (perm != null && !perm.isEmpty() && !player.hasPermission(perm)) {
                        continue; // Player lacks access silently
                    }

                    if (holdPlayers.contains(playerId)) {
                        continue; // Skip teleportation if the player logged in inside the portal
                    }

                    boolean instant = (vehicle != null) || player.isGliding() || player.isFlying();
                    long delayMillis = instant ? 0 : portal.getConfig().getTeleportDelay() * 1000L;

                    long startTime = teleportWarmups.computeIfAbsent(playerId, k -> {
                        if (!instant) {
                            int ticks = portal.getConfig().getTeleportDelay() * 20;
                            if (nauseaType != null) {
                                player.addPotionEffect(new PotionEffect(nauseaType, ticks + 60, 1));
                            }
                            nauseaPlayers.add(playerId);
                        }
                        player.playSound(player.getLocation(), Sound.BLOCK_PORTAL_TRIGGER, 0.5f, 1.0f);
                        return now;
                    });

                    if (now - startTime >= delayMillis) {
                        teleportWarmups.remove(playerId);
                        nauseaPlayers.remove(playerId);
                        if (nauseaType != null) {
                            player.removePotionEffect(nauseaType);
                        }
                        recentTeleports.put(playerId, now); // Cooldown to avoid loops
                        holdPlayers.add(playerId); // Must leave portal before re-teleporting
                        teleportPlayer(player, portal);
                    }
                } else {
                    holdPlayers.remove(playerId);
                    teleportWarmups.remove(playerId);
                    if (nauseaPlayers.remove(playerId)) {
                        if (nauseaType != null) {
                            player.removePotionEffect(nauseaType);
                        }
                    }
                }
            }
            
            Set<UUID> currentlyInsideEntities = new HashSet<>();
            
            // Handle standalone non-player entities (mobs, boats, minecarts) for all active portals
            for (ActivePortal portal : plugin.getPortalManager().getActivePortals()) {
                if (portal.isBroken()) continue;
                World world = portal.getWorld();
                if (world == null) continue;
                
                boolean anyChunkLoaded = false;
                for (long key : portal.getChunkKeys()) {
                    if (world.isChunkLoaded((int) (key >> 32), (int) key)) {
                        anyChunkLoaded = true;
                        break;
                    }
                }
                if (!anyChunkLoaded) continue;
                
                double cx = (portal.getInsideMinX() + portal.getInsideMaxX()) / 2.0 + 0.5;
                double cy = (portal.getInsideMinY() + portal.getInsideMaxY()) / 2.0 + 0.5;
                double cz = (portal.getInsideMinZ() + portal.getInsideMaxZ()) / 2.0 + 0.5;
                
                double ex = (portal.getInsideMaxX() - portal.getInsideMinX()) / 2.0 + 0.5;
                double ey = (portal.getInsideMaxY() - portal.getInsideMinY()) / 2.0 + 0.5;
                double ez = (portal.getInsideMaxZ() - portal.getInsideMinZ()) / 2.0 + 0.5;
                
                Location center = new Location(world, cx, cy, cz);
                java.util.Collection<org.bukkit.entity.Entity> entities = world.getNearbyEntities(center, ex + 1.0, ey + 1.0, ez + 1.0);
                
                for (org.bukkit.entity.Entity entity : entities) {
                    if (entity instanceof Player || entity instanceof org.bukkit.entity.Item) continue;
                    if (entity.getVehicle() != null) continue; // Let the root vehicle handle all passengers
                    
                    if (portal.containsInsideBlock(entity.getLocation())) {
                        UUID id = entity.getUniqueId();
                        currentlyInsideEntities.add(id);
                        
                        if (holdEntities.contains(id)) continue;
                        
                        long lastTp = recentTeleports.getOrDefault(id, 0L);
                        if (now - lastTp < 2000) continue; // 2 seconds cooldown
                        
                        recentTeleports.put(id, now);
                        holdEntities.add(id);
                        teleportNonPlayerEntity(entity, portal);
                    }
                }
            }
            
            // Prune holdEntities for standalone entities that are no longer inside ANY portal
            holdEntities.removeIf(id -> {
                if (currentlyInsideEntities.contains(id)) return false;
                long lastTp = recentTeleports.getOrDefault(id, 0L);
                if (now - lastTp < 3000) return false; // Retain hold during transit margin
                return true;
            });
            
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
        org.bukkit.event.player.PlayerTeleportEvent.TeleportCause c = event.getCause();
        if (c == org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.END_PORTAL ||
            c == org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.NETHER_PORTAL ||
            c == org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.END_GATEWAY) {
            if (isInsideCustomPortal(event.getFrom(), event.getPlayer().getLocation())) {
                event.setCancelled(true);
            }
        }
    }
    
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityTeleport(org.bukkit.event.entity.EntityTeleportEvent event) {
        if (teleportingEntities.contains(event.getEntity().getUniqueId())) return;
        if (isInsideCustomPortal(event.getFrom(), event.getEntity().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamageAllowed(org.bukkit.event.entity.EntityDamageEvent event) {
        org.bukkit.event.entity.EntityDamageEvent.DamageCause cause = event.getCause();
        if (cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.LAVA ||
            cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.FIRE ||
            cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.FIRE_TICK ||
            cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.DROWNING ||
            cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.HOT_FLOOR ||
            cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.SUFFOCATION) {
            
            if (isInsideCustomPortal(event.getEntity().getLocation(), null)) {
                event.setCancelled(true);
                event.getEntity().setFireTicks(0); // Extinguish if on fire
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

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDismount(org.spigotmc.event.entity.EntityDismountEvent event) {
        org.bukkit.entity.Entity vehicle = event.getDismounted();
        
        if (vehicle != null && forcedEjects.contains(vehicle.getUniqueId())) {
            return; // Allow our own programmatic ejects
        }

        if (vehicle != null && isInsideCustomPortal(vehicle.getLocation(), null)) {
            event.setCancelled(true); // Prevent vanilla submerged ejection
        }
    }

    /**
     * Gets the spawn location from a portal's pre-computed center,
     * applying the player's current yaw and pitch.
     */
    private Location getPortalSpawnLocation(ActivePortal portal, Location currentLoc) {
        Location center = portal.getCachedSpawnCenter();
        if (center == null) return null;
        Location spawnLoc = center.clone();
        spawnLoc.setYaw(currentLoc.getYaw());
        spawnLoc.setPitch(currentLoc.getPitch());
        return spawnLoc;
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

                double dx = Math.abs(p.getInsideMinX() - targetX);
                double dy = Math.abs(p.getInsideMinY() - currentLoc.getBlockY());
                double dz = Math.abs(p.getInsideMinZ() - targetZ);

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
                Location spawnLoc = getPortalSpawnLocation(targetPortal, currentLoc);
                if (spawnLoc != null) {
                    targetLoc = spawnLoc;
                }
            } else {
                // No nearby portal found — generate a new return portal
                ActivePortal newP = plugin.getPortalManager()
                        .generateBasicPortal(targetLoc.getBlock().getLocation(), portal.getConfig());
                Location spawnLoc = getPortalSpawnLocation(newP, currentLoc);
                if (spawnLoc != null) {
                    targetLoc = spawnLoc;
                }
            }

            // Play exit sound before teleporting
            player.playSound(player.getLocation(), Sound.BLOCK_PORTAL_TRAVEL, 0.5f, 1.0f);

            final Location finalTargetLoc = targetLoc;

            // Gather leashed entities
            java.util.List<org.bukkit.entity.LivingEntity> leashedEntities = new java.util.ArrayList<>();
            for (org.bukkit.entity.Entity e : player.getNearbyEntities(10, 10, 10)) {
                if (e instanceof org.bukkit.entity.LivingEntity) {
                    org.bukkit.entity.LivingEntity living = (org.bukkit.entity.LivingEntity) e;
                    if (living.isLeashed() && player.equals(living.getLeashHolder())) {
                        leashedEntities.add(living);
                        living.setLeashHolder(null); // Unplug leash
                    }
                }
            }

            org.bukkit.entity.Entity vehicle = player.getVehicle();
            if (vehicle != null) {
                org.bukkit.util.Vector velocity = vehicle.getVelocity();
                
                java.util.List<org.bukkit.entity.Entity> passengers = new java.util.ArrayList<>(vehicle.getPassengers());
                
                forcedEjects.add(vehicle.getUniqueId());
                vehicle.eject(); // Remove all passengers so we can safely teleport the vehicle
                forcedEjects.remove(vehicle.getUniqueId());

                teleportingEntities.add(vehicle.getUniqueId());
                VersionHelper.teleportEntity(vehicle, finalTargetLoc, plugin, vehicleSuccess -> {
                    teleportingEntities.remove(vehicle.getUniqueId());
                    if (vehicleSuccess) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            org.bukkit.entity.Entity mainEnt = vehicle;
                            if (!mainEnt.isValid()) {
                                org.bukkit.entity.Entity found = Bukkit.getEntity(vehicle.getUniqueId());
                                if (found != null && found.isValid()) mainEnt = found;
                            }
                            if (mainEnt.isValid()) {
                                mainEnt.setVelocity(velocity);
                            }
                            
                            for (org.bukkit.entity.Entity passenger : passengers) {
                                teleportingEntities.add(passenger.getUniqueId());
                                VersionHelper.teleportEntity(passenger, finalTargetLoc, plugin, pSuccess -> {
                                    teleportingEntities.remove(passenger.getUniqueId());
                                    if (pSuccess) {
                                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                            org.bukkit.entity.Entity rEnt = vehicle;
                                            if (!rEnt.isValid()) {
                                                org.bukkit.entity.Entity f = Bukkit.getEntity(vehicle.getUniqueId());
                                                if (f != null && f.isValid()) rEnt = f;
                                            }
                                            
                                            org.bukkit.entity.Entity rPass = passenger;
                                            if (!rPass.isValid()) {
                                                org.bukkit.entity.Entity f = Bukkit.getEntity(passenger.getUniqueId());
                                                if (f != null && f.isValid()) rPass = f;
                                            }
                                            
                                            if (rEnt.isValid() && rPass.isValid()) rEnt.addPassenger(rPass);
                                            
                                            if (passenger.equals(player)) {
                                                player.playSound(player.getLocation(), Sound.BLOCK_PORTAL_TRAVEL, 0.5f, 1.0f);
                                                player.getLocation().getWorld().spawnParticle(org.bukkit.Particle.PORTAL, player.getLocation(), 50, 0.5, 1, 0.5, 0.1);
                                                finalTargetLoc.getWorld().spawnParticle(org.bukkit.Particle.PORTAL, finalTargetLoc, 50, 0.5, 1, 0.5, 0.1);
                                                
                                                if (isReturn) {
                                                    if (portal.getConfig().isEnableReturnTeleportMessage()) {
                                                        player.sendMessage("§a" + portal.getConfig().getReturnTeleportMessage());
                                                    }
                                                } else {
                                                    if (portal.getConfig().isEnableTeleportMessage()) {
                                                        player.sendMessage("§a" + portal.getConfig().getTeleportMessage());
                                                    }
                                                }
                                            }
                                        }, 2L);
                                    } else {
                                        if (passenger.equals(player)) {
                                            player.sendMessage("§cPlayer teleport failed after vehicle teleport.");
                                        }
                                    }
                                });
                            }
                            
                            // Relink leashed entities
                            for (org.bukkit.entity.LivingEntity leashed : leashedEntities) {
                                VersionHelper.teleportEntity(leashed, finalTargetLoc, plugin, s -> {
                                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                        org.bukkit.entity.LivingEntity rLeashed = leashed;
                                        if (!rLeashed.isValid()) {
                                            org.bukkit.entity.Entity f = Bukkit.getEntity(leashed.getUniqueId());
                                            if (f instanceof org.bukkit.entity.LivingEntity && f.isValid()) rLeashed = (org.bukkit.entity.LivingEntity) f;
                                        }
                                        if (rLeashed.isValid() && player.isValid()) rLeashed.setLeashHolder(player);
                                    }, 2L);
                                });
                            }
                        });
                    } else {
                        player.sendMessage("§cVehicle teleport failed.");
                    }
                });
            } else {
                // Teleport (async on Paper, sync on Spigot) via VersionHelper
                teleportingEntities.add(player.getUniqueId());
                VersionHelper.teleportEntity(player, finalTargetLoc, plugin, success -> {
                    teleportingEntities.remove(player.getUniqueId());
                    if (success) {
                        player.playSound(player.getLocation(), Sound.BLOCK_PORTAL_TRAVEL, 0.5f, 1.0f);
                        player.getLocation().getWorld().spawnParticle(org.bukkit.Particle.PORTAL, player.getLocation(), 50, 0.5, 1, 0.5, 0.1);
                        finalTargetLoc.getWorld().spawnParticle(org.bukkit.Particle.PORTAL, finalTargetLoc, 50, 0.5, 1, 0.5, 0.1);
                        
                        // Relink leashed entities
                        for (org.bukkit.entity.LivingEntity leashed : leashedEntities) {
                            VersionHelper.teleportEntity(leashed, finalTargetLoc, plugin, s -> {
                                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                    org.bukkit.entity.LivingEntity rLeashed = leashed;
                                    if (!rLeashed.isValid()) {
                                        org.bukkit.entity.Entity f = Bukkit.getEntity(leashed.getUniqueId());
                                        if (f instanceof org.bukkit.entity.LivingEntity && f.isValid()) rLeashed = (org.bukkit.entity.LivingEntity) f;
                                    }
                                    if (rLeashed.isValid() && player.isValid()) rLeashed.setLeashHolder(player);
                                }, 2L);
                            });
                        }
                        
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
            }
        });
    }

    private void teleportNonPlayerEntity(org.bukkit.entity.Entity entity, ActivePortal portal) {
        World targetWorld = Bukkit.getWorld(portal.getConfig().getTargetWorld());
        Location currentLoc = entity.getLocation();

        final boolean isReturn = targetWorld != null && currentLoc.getWorld().equals(targetWorld);
        if (isReturn) {
            targetWorld = Bukkit.getWorlds().get(0);
        }

        if (targetWorld == null) return;

        int targetX = currentLoc.getBlockX();
        int targetZ = currentLoc.getBlockZ();
        final World finalTargetWorld = targetWorld;

        VersionHelper.getChunkAtAsync(finalTargetWorld, targetX >> 4, targetZ >> 4, plugin, () -> {
            if (!entity.isValid()) return;

            Block topBlock = getSafeTopBlock(finalTargetWorld, targetX, targetZ);
            Location targetLoc;
            if (topBlock.getY() > -64) {
                targetLoc = topBlock.getLocation().add(0.5, 1, 0.5);
                targetLoc.setYaw(currentLoc.getYaw());
                targetLoc.setPitch(currentLoc.getPitch());
            } else {
                targetLoc = finalTargetWorld.getSpawnLocation();
            }

            ActivePortal targetPortal = null;
            int linkDist = portal.getConfig().getLinkDistance();
            double closestDistSq = Double.MAX_VALUE;

            for (ActivePortal p : plugin.getPortalManager().getPortalsByConfig(portal.getConfig().getId())) {
                if (p.isBroken()) continue;
                if (!p.getWorld().equals(finalTargetWorld)) continue;

                double dx = Math.abs(p.getInsideMinX() - targetX);
                double dy = Math.abs(p.getInsideMinY() - currentLoc.getBlockY());
                double dz = Math.abs(p.getInsideMinZ() - targetZ);

                if (dx <= linkDist && dy <= linkDist && dz <= linkDist) {
                    double distSq = dx * dx + dy * dy + dz * dz;
                    if (distSq < closestDistSq) {
                        closestDistSq = distSq;
                        targetPortal = p;
                    }
                }
            }

            if (targetPortal != null) {
                Location spawnLoc = getPortalSpawnLocation(targetPortal, currentLoc);
                if (spawnLoc != null) targetLoc = spawnLoc;
            } else {
                ActivePortal newP = plugin.getPortalManager()
                        .generateBasicPortal(targetLoc.getBlock().getLocation(), portal.getConfig());
                Location spawnLoc = getPortalSpawnLocation(newP, currentLoc);
                if (spawnLoc != null) targetLoc = spawnLoc;
            }
            
            // Push non-player entity 1.5 blocks forward
            org.bukkit.util.Vector dir = targetLoc.getDirection().setY(0);
            if (dir.lengthSquared() > 0) {
                targetLoc.add(dir.normalize().multiply(1.5));
            }
            final Location finalTargetLoc = targetLoc;

            // Gather leashed entities
            java.util.List<org.bukkit.entity.LivingEntity> leashedEntities = new java.util.ArrayList<>();
            for (org.bukkit.entity.Entity e : entity.getNearbyEntities(10, 10, 10)) {
                if (e instanceof org.bukkit.entity.LivingEntity) {
                    org.bukkit.entity.LivingEntity living = (org.bukkit.entity.LivingEntity) e;
                    if (living.isLeashed() && entity.equals(living.getLeashHolder())) {
                        leashedEntities.add(living);
                        living.setLeashHolder(null); // Unplug leash
                    }
                }
            }

            // Extract passengers using a copied list safely
            java.util.List<org.bukkit.entity.Entity> passengers = new java.util.ArrayList<>(entity.getPassengers());
            if (!passengers.isEmpty()) {
                forcedEjects.add(entity.getUniqueId());
                entity.eject(); // Remove passengers safely
                forcedEjects.remove(entity.getUniqueId());
            }

            org.bukkit.util.Vector velocity = entity.getVelocity();
            teleportingEntities.add(entity.getUniqueId());
            VersionHelper.teleportEntity(entity, finalTargetLoc, plugin, success -> {
                teleportingEntities.remove(entity.getUniqueId());
                if (success) {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        org.bukkit.entity.Entity mainEnt = entity;
                        if (!mainEnt.isValid()) {
                            org.bukkit.entity.Entity found = Bukkit.getEntity(entity.getUniqueId());
                            if (found != null && found.isValid()) mainEnt = found;
                        }
                        if (mainEnt.isValid()) {
                            mainEnt.setVelocity(velocity);
                            mainEnt.getLocation().getWorld().spawnParticle(org.bukkit.Particle.PORTAL, mainEnt.getLocation(), 30, 0.5, 1, 0.5, 0.1);
                        }
                        finalTargetLoc.getWorld().spawnParticle(org.bukkit.Particle.PORTAL, finalTargetLoc, 30, 0.5, 1, 0.5, 0.1);
                        
                        // Teleport and Remount Passengers
                        for (org.bukkit.entity.Entity passenger : passengers) {
                            teleportingEntities.add(passenger.getUniqueId());
                            VersionHelper.teleportEntity(passenger, finalTargetLoc, plugin, pSuccess -> {
                                teleportingEntities.remove(passenger.getUniqueId());
                                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                    org.bukkit.entity.Entity rEnt = entity;
                                    if (!rEnt.isValid()) {
                                        org.bukkit.entity.Entity f = Bukkit.getEntity(entity.getUniqueId());
                                        if (f != null && f.isValid()) rEnt = f;
                                    }
                                    
                                    org.bukkit.entity.Entity rPass = passenger;
                                    if (!rPass.isValid()) {
                                        org.bukkit.entity.Entity f = Bukkit.getEntity(passenger.getUniqueId());
                                        if (f != null && f.isValid()) rPass = f;
                                    }
                                    
                                    if (rEnt.isValid() && rPass.isValid()) rEnt.addPassenger(rPass);
                                }, 2L);
                            });
                        }
                        
                        // Relink leashed entities
                        for (org.bukkit.entity.LivingEntity leashed : leashedEntities) {
                            VersionHelper.teleportEntity(leashed, finalTargetLoc, plugin, s -> {
                                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                    org.bukkit.entity.Entity rEnt = entity;
                                    if (!rEnt.isValid()) {
                                        org.bukkit.entity.Entity f = Bukkit.getEntity(entity.getUniqueId());
                                        if (f != null && f.isValid()) rEnt = f;
                                    }
                                    
                                    org.bukkit.entity.LivingEntity rLeashed = leashed;
                                    if (!rLeashed.isValid()) {
                                        org.bukkit.entity.Entity f = Bukkit.getEntity(leashed.getUniqueId());
                                        if (f instanceof org.bukkit.entity.LivingEntity && f.isValid()) rLeashed = (org.bukkit.entity.LivingEntity) f;
                                    }
                                    
                                    if (rLeashed.isValid() && rEnt.isValid()) rLeashed.setLeashHolder(rEnt);
                                }, 2L);
                            });
                        }
                    });
                }
            });
        });
    }
}
