package com.playerportals.listener;

import com.playerportals.PlayerPortalsPlugin;
import com.playerportals.manager.ActivePortal;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.Location;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;

public class PortalPhysicsListener implements Listener {

    private final PlayerPortalsPlugin plugin;

    public PortalPhysicsListener(PlayerPortalsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockFromTo(BlockFromToEvent event) {
        Location loc = event.getBlock().getLocation();
        Location toLoc = event.getToBlock().getLocation();
        
        // Prevent fluids inside portal from flowing out
        if (plugin.getPortalManager().getPortalAtInsideBlock(loc) != null) {
            event.setCancelled(true);
            return;
        }
        // Prevent fluids from flowing into the portal
        if (plugin.getPortalManager().getPortalAtInsideBlock(toLoc) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPhysics(BlockPhysicsEvent event) {
        Location loc = event.getBlock().getLocation();
        if (plugin.getPortalManager().getPortalAtInsideBlock(loc) != null || plugin.getPortalManager().getPortalAtFrameBlock(loc) != null) {
            event.setCancelled(true);
        }
    }
    
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Location loc = event.getBlock().getLocation();
        // Simple destruction logic: if a frame or inside is broken, remove the portal
        ActivePortal portal = plugin.getPortalManager().getPortalAtFrameBlock(loc);
        if (portal == null) {
            portal = plugin.getPortalManager().getPortalAtInsideBlock(loc);
        }
        
        if (portal != null) {
            plugin.getPortalManager().removePortal(portal);
        }
    }
    
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Location loc = event.getBlock().getLocation();
        ActivePortal portal = plugin.getPortalManager().getPortalAtInsideBlock(loc);
        if (portal != null) {
            // Do not break if the placed block exactly matches the portal's inside material
            if (event.getBlock().getType() == portal.getConfig().getInsideMaterial()) {
                return;
            }
            plugin.getPortalManager().removePortal(portal);
        }
    }
    
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        ActivePortal portal = plugin.getPortalManager().getPortalAtInsideBlock(event.getBlockClicked().getRelative(event.getBlockFace()).getLocation());
        if (portal != null) {
            // Always cancel emptying a bucket inside a formed portal to prevent replacing its contents
            event.setCancelled(true);
        }
    }
    
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        ActivePortal portal = plugin.getPortalManager().getPortalAtInsideBlock(event.getBlockClicked().getLocation());
        if (portal != null) {
            plugin.getPortalManager().removePortal(portal);
        }
    }
}
