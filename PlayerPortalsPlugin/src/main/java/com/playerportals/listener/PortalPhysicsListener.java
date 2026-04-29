package com.playerportals.listener;

import com.playerportals.PlayerPortalsPlugin;
import com.playerportals.manager.ActivePortal;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.block.Block;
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
        // Prevent fluids inside portal from flowing out
        if (plugin.getPortalManager().getPortalAtInsideBlock(event.getBlock()) != null) {
            event.setCancelled(true);
            return;
        }
        // Prevent fluids from flowing into the portal
        if (plugin.getPortalManager().getPortalAtInsideBlock(event.getToBlock()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPhysics(BlockPhysicsEvent event) {
        Block block = event.getBlock();
        if (plugin.getPortalManager().getPortalAtInsideBlock(block) != null || plugin.getPortalManager().getPortalAtFrameBlock(block) != null) {
            event.setCancelled(true);
        }
    }
    
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        // Simple destruction logic: if a frame or inside is broken, remove the portal
        ActivePortal portal = plugin.getPortalManager().getPortalAtFrameBlock(block);
        if (portal == null) {
            portal = plugin.getPortalManager().getPortalAtInsideBlock(block);
        }
        
        if (portal != null) {
            plugin.getPortalManager().removePortal(portal);
        }
    }
    
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        ActivePortal portal = plugin.getPortalManager().getPortalAtInsideBlock(event.getBlock());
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
        ActivePortal portal = plugin.getPortalManager().getPortalAtInsideBlock(event.getBlockClicked().getRelative(event.getBlockFace()));
        if (portal != null) {
            // Always cancel emptying a bucket inside a formed portal to prevent replacing its contents
            event.setCancelled(true);
        }
    }
    
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        ActivePortal portal = plugin.getPortalManager().getPortalAtInsideBlock(event.getBlockClicked());
        if (portal != null) {
            plugin.getPortalManager().removePortal(portal);
        }
    }
}
