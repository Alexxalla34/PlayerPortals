package com.playerportals.listener;

import com.playerportals.PlayerPortalsPlugin;
import com.playerportals.config.PortalConfig;
import com.playerportals.manager.ActivePortal;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class PortalCreationListener implements Listener {

    private final PlayerPortalsPlugin plugin;

    public PortalCreationListener(PlayerPortalsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        
        Block clickedBlock = event.getClickedBlock();
        if (clickedBlock == null) return;
        
        ItemStack item = event.getItem();
        if (item == null) return;
        
        // Optimize: skip if there are no portal configs that match this lighter
        Set<String> masterFailures = new LinkedHashSet<>();
        Set<String> permFailures = new LinkedHashSet<>();
        for (PortalConfig config : plugin.getConfigsForLighter(item.getType())) {
            if (!config.isEnabled()) continue;
            boolean isFrameClick = clickedBlock.getType() == config.getFrameMaterial();
            boolean isFloorClick = config.isHorizontal() && event.getBlockFace() == BlockFace.UP;

            if (!isFrameClick && !isFloorClick) continue;
            
            Player player = event.getPlayer();
            if (!player.hasPermission("playerportals.light.*") && !player.hasPermission("playerportals.light." + config.getId())) {
                permFailures.add("§cYou do not have permission to light the " + config.getDisplayName() + " portal.");
                continue;
            }
            
            List<Block> starts = new ArrayList<>();
            
            if (isFrameClick) {
                starts.add(clickedBlock.getRelative(event.getBlockFace()));
                if (config.isHorizontal() && (event.getBlockFace() == BlockFace.UP || event.getBlockFace() == BlockFace.DOWN)) {
                    starts.add(clickedBlock.getRelative(BlockFace.NORTH));
                    starts.add(clickedBlock.getRelative(BlockFace.SOUTH));
                    starts.add(clickedBlock.getRelative(BlockFace.EAST));
                    starts.add(clickedBlock.getRelative(BlockFace.WEST));
                }
            }
            if (isFloorClick) {
                starts.add(clickedBlock.getRelative(event.getBlockFace()));
            }

            for (Block start : starts) {
                if (!start.getType().isSolid()) {
                    
                    // Already a portal?
                    if (plugin.getPortalManager().getPortalAtInsideBlock(start.getLocation()) != null) {
                        continue;
                    }
                    
                    List<String> failures = new ArrayList<>();
                    ActivePortal portal = plugin.getPortalManager().tryCreatePortal(clickedBlock, start, config, event.getPlayer(), failures);
                    if (portal != null) {
                        event.setCancelled(true);
                        event.setUseInteractedBlock(Event.Result.DENY);
                        event.setUseItemInHand(Event.Result.DENY);
                        
                        // Fix bucket placement glitched air block on client side and force server state
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            for (int x = portal.getInsideMin().getBlockX(); x <= portal.getInsideMax().getBlockX(); x++) {
                                for (int y = portal.getInsideMin().getBlockY(); y <= portal.getInsideMax().getBlockY(); y++) {
                                    for (int z = portal.getInsideMin().getBlockZ(); z <= portal.getInsideMax().getBlockZ(); z++) {
                                        Block b = portal.getWorld().getBlockAt(x, y, z);
                                        if (b.getType() != portal.getConfig().getInsideMaterial()) {
                                            b.setType(portal.getConfig().getInsideMaterial(), false);
                                        }
                                        event.getPlayer().sendBlockChange(b.getLocation(), b.getBlockData());
                                    }
                                }
                            }
                        }, 1L);
                        
                        // Consume lighter logic in a scheduled task to avoid vanilla survival desyncs
                        if (event.getPlayer().getGameMode() != GameMode.CREATIVE) {
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                if (item.getType().toString().contains("BUCKET") && item.getType() != Material.BUCKET) {
                                    event.getPlayer().getInventory().setItem(event.getHand(), new ItemStack(Material.BUCKET));
                                } else if (item.getItemMeta() instanceof Damageable) {
                                    Damageable dmg = (Damageable) item.getItemMeta();
                                    dmg.setDamage(dmg.getDamage() + 1);
                                    item.setItemMeta((ItemMeta) dmg);
                                    if (dmg.getDamage() >= item.getType().getMaxDurability()) {
                                        item.setAmount(item.getAmount() - 1);
                                    }
                                } else {
                                    item.setAmount(item.getAmount() - 1);
                                }
                            });
                        }
                        return; // Found and created a portal, stop checking starts/configs
                    } else {
                        masterFailures.addAll(failures);
                    }
                }
            }
        }
        
        for (String msg : permFailures) {
            event.getPlayer().sendMessage(msg);
        }
        
        for (String msg : masterFailures) {
            plugin.getPortalManager().debug(msg, event.getPlayer());
        }
    }
}
