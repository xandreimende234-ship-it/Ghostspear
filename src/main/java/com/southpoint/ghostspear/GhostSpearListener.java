package com.southpoint.ghostspear;

import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class GhostSpearListener implements Listener {
   private final GhostSpearPlugin plugin;

   public GhostSpearListener(GhostSpearPlugin plugin) {
      this.plugin = plugin;
   }

   @EventHandler
   public void onSwing(PlayerAnimationEvent event) {
      if (event.getAnimationType() == PlayerAnimationType.ARM_SWING) {
         Player player = event.getPlayer();
         if (this.plugin.isGhostSpear(player.getInventory().getItemInMainHand())) {
            if (player.hasPermission("ghostspear.use")) {
               if (!this.plugin.isGhosted(player)) {
                  this.plugin.enterGhostMode(player);
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGH)
   public void onGhostSpearHit(EntityDamageByEntityEvent event) {
      if (event.getDamager() instanceof Player player) {
         if (this.plugin.isGhosted(player)) {
            if (this.plugin.isGhostSpear(player.getInventory().getItemInMainHand())) {
               if (player.hasPermission("ghostspear.use")) {
                  if (event.getEntity() instanceof LivingEntity target) {
                     if (!this.plugin.isVessel(target)) {
                        if (!target.equals(player)) {
                           event.setCancelled(true);
                           this.plugin.performLunge(player, target);
                        }
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGH)
   public void onVesselDamaged(EntityDamageByEntityEvent event) {
      UUID ownerId = this.plugin.getVesselOwner(event.getEntity());
      if (ownerId != null) {
         event.setCancelled(true);
         Player owner = this.plugin.getServer().getPlayer(ownerId);
         if (owner != null && owner.isOnline()) {
            double amount = event.getDamage();
            owner.damage(amount, event.getDamager());
            if (owner.isDead() || owner.getHealth() <= 0.0) {
               this.plugin.endGhostMode(owner, true);
            }
         } else {
            event.getEntity().remove();
         }
      }
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent event) {
      Player joined = event.getPlayer();

      for (UUID ghostId : this.plugin.getGhostedPlayerIds()) {
         Player ghosted = Bukkit.getPlayer(ghostId);
         if (ghosted != null && !ghosted.equals(joined)) {
            joined.hidePlayer(this.plugin, ghosted);
         }
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      this.plugin.endGhostMode(event.getPlayer(), true);
   }

   @EventHandler
   public void onDeath(PlayerDeathEvent event) {
      this.plugin.endGhostMode(event.getEntity(), true);
   }
}
