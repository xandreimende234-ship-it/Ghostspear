package com.southpoint.ghostspear;

import com.southpoint.momentumspeed.MomentumSpeedModule;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.EntityEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

public final class GhostSpearPlugin extends JavaPlugin implements CommandExecutor {
   public static final long GHOST_MODE_TIMEOUT_TICKS = 100L;
   private NamespacedKey ghostSpearKey;
   private NamespacedKey vesselOwnerKey;
   private final Map<UUID, GhostState> activeGhosts = new HashMap<>();
   private MomentumSpeedModule momentumSpeed;

   public void onEnable() {
      this.ghostSpearKey = new NamespacedKey(this, "ghost_spear");
      this.vesselOwnerKey = new NamespacedKey(this, "vessel_owner");
      this.getServer().getPluginManager().registerEvents(new GhostSpearListener(this), this);

      PluginCommand makespear = this.getCommand("makespear");
      if (makespear != null) {
         makespear.setExecutor(this);
      }

      PluginCommand cancelghost = this.getCommand("cancelghost");
      if (cancelghost != null) {
         cancelghost.setExecutor(this);
      }

      this.momentumSpeed = new MomentumSpeedModule(this);
      this.momentumSpeed.enable();

      this.getLogger().info("GhostSpear + MomentumSpeed enabled.");
   }

   public void onDisable() {
      if (this.momentumSpeed != null) {
         this.momentumSpeed.disable();
      }

      for (UUID id : new ArrayList<>(this.activeGhosts.keySet())) {
         Player p = Bukkit.getPlayer(id);
         if (p != null) {
            this.endGhostMode(p, true);
         }
      }
   }

   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (sender instanceof Player player) {
         switch (command.getName().toLowerCase()) {
            case "makespear":
               if (!player.hasPermission("ghostspear.craft")) {
                  player.sendMessage(Component.text("You don't have permission to do that.", NamedTextColor.RED));
                  return true;
               } else {
                  ItemStack held = player.getInventory().getItemInMainHand();
                  if (held != null && held.getType() != Material.AIR) {
                     ItemMeta meta = held.getItemMeta();
                     if (meta == null) {
                        player.sendMessage(Component.text("That item can't be made into a Ghost Spear.", NamedTextColor.RED));
                        return true;
                     }

                     meta.getPersistentDataContainer().set(this.ghostSpearKey, PersistentDataType.BYTE, (byte)1);
                     meta.setUnbreakable(true);
                     meta.displayName(Component.text("Ghost Spear", NamedTextColor.LIGHT_PURPLE));
                     List<Component> lore = new ArrayList<>();
                     lore.add(Component.text("Left-click: slip into the ghost state", NamedTextColor.GRAY));
                     lore.add(Component.text("Land a hit while ghosted: dash onto your target and finish them", NamedTextColor.GRAY));
                     meta.lore(lore);
                     held.setItemMeta(meta);
                     player.sendMessage(Component.text("Your weapon is now a Ghost Spear.", NamedTextColor.LIGHT_PURPLE));
                     return true;
                  }

                  player.sendMessage(Component.text("Hold the weapon you want to turn into a Ghost Spear first.", NamedTextColor.RED));
                  return true;
               }
            case "cancelghost":
               if (!this.activeGhosts.containsKey(player.getUniqueId())) {
                  player.sendMessage(Component.text("You're not in the ghost state.", NamedTextColor.RED));
                  return true;
               }

               this.endGhostMode(player, true);
               player.sendMessage(Component.text("Ghost state cancelled.", NamedTextColor.YELLOW));
               return true;
            default:
               return false;
         }
      } else {
         sender.sendMessage(Component.text("Only a player can use this.", NamedTextColor.RED));
         return true;
      }
   }
   public boolean isGhostSpear(ItemStack item) {
      if (item == null) {
         return false;
      }

      ItemMeta meta = item.getItemMeta();
      if (meta == null) {
         return false;
      }

      Byte tag = meta.getPersistentDataContainer().get(this.ghostSpearKey, PersistentDataType.BYTE);
      return tag != null && tag == 1;
   }

   public boolean isGhosted(Player player) {
      return this.activeGhosts.containsKey(player.getUniqueId());
   }

   public Set<UUID> getGhostedPlayerIds() {
      return new HashSet<>(this.activeGhosts.keySet());
   }

   public boolean isVessel(Entity entity) {
      return this.getVesselOwner(entity) != null;
   }

   public UUID getVesselOwner(Entity entity) {
      if (entity instanceof ArmorStand stand) {
         String raw = stand.getPersistentDataContainer().get(this.vesselOwnerKey, PersistentDataType.STRING);
         if (raw == null) {
            return null;
         }

         try {
            return UUID.fromString(raw);
         } catch (IllegalArgumentException e) {
            return null;
         }
      } else {
         return null;
      }
   }

   public void enterGhostMode(Player player) {
      if (!this.isGhosted(player)) {
         Location freezeSpot = player.getLocation().clone();
         ArmorStand vessel = player.getWorld().spawn(freezeSpot, ArmorStand.class, stand -> {
            stand.setGravity(false);
            stand.setInvisible(false);
            stand.setVisible(true);
            stand.setArms(true);
            stand.setBasePlate(false);
            stand.setSmall(false);
            stand.setInvulnerable(false);
            stand.setCollidable(true);
            stand.setCustomName(player.getName());
            stand.setCustomNameVisible(true);
            stand.getPersistentDataContainer().set(this.vesselOwnerKey, PersistentDataType.STRING, player.getUniqueId().toString());
         });
         EntityEquipment vesselEquipment = vessel.getEquipment();
         EntityEquipment playerEquipment = player.getEquipment();
         if (vesselEquipment != null && playerEquipment != null) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta skullMeta) {
               skullMeta.setOwnerProfile(player.getPlayerProfile());
               head.setItemMeta(skullMeta);
            }

            vesselEquipment.setHelmet(head);
            vesselEquipment.setChestplate(playerEquipment.getChestplate());
            vesselEquipment.setLeggings(playerEquipment.getLeggings());
            vesselEquipment.setBoots(playerEquipment.getBoots());
            vesselEquipment.setItemInMainHand(playerEquipment.getItemInMainHand());
            vesselEquipment.setItemInOffHand(playerEquipment.getItemInOffHand());
         }

         for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.equals(player)) {
               other.hidePlayer(this, player);
            }
         }

         player.setCollidable(false);
         player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.6F, 0.7F);
         player.sendMessage(Component.text("You slip out of your body. Land a hit with the spear to strike.", NamedTextColor.LIGHT_PURPLE));
         BukkitTask timeoutTask = Bukkit.getScheduler().runTaskLater(this, () -> {
            GhostState state = this.activeGhosts.get(player.getUniqueId());
            if (state != null) {
               if (state.getVessel() != null && !state.getVessel().isDead()) {
                  player.teleport(state.getVessel().getLocation());
               }

               player.sendMessage(Component.text("You snap back into your body.", NamedTextColor.GRAY));
               this.endGhostMode(player, true);
            }
         }, 100L);
         this.activeGhosts.put(player.getUniqueId(), new GhostState(vessel, timeoutTask));
      }
   }

   public void endGhostMode(Player player, boolean removeVessel) {
      GhostState state = this.activeGhosts.remove(player.getUniqueId());
      if (state != null) {
         if (state.getTimeoutTask() != null) {
            state.getTimeoutTask().cancel();
         }

         if (removeVessel && state.getVessel() != null && !state.getVessel().isDead()) {
            state.getVessel().remove();
         }

         for (Player other : Bukkit.getOnlinePlayers()) {
            other.showPlayer(this, player);
         }

         player.setCollidable(true);
      }
   }

   public void performLunge(Player player, LivingEntity target) {
      Location targetLoc = target.getLocation();
      Vector approach = player.getEyeLocation().getDirection().normalize().multiply(-1.2);
      Location destination = targetLoc.clone().add(approach);
      destination.setY(targetLoc.getY());
      destination.setDirection(targetLoc.toVector().subtract(destination.toVector()));
      player.teleport(destination);
      player.getWorld().playSound(destination, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.0F);
      target.getWorld().spawnParticle(Particle.PORTAL, target.getLocation().add(0.0, 1.0, 0.0), 40, 0.4, 0.6, 0.4, 0.05);
      this.endGhostMode(player, true);
      double lethal = (target.getHealth() + target.getAbsorptionAmount() + 4.0) * 100.0;
      target.damage(lethal, player);
      target.playEffect(EntityEffect.HURT);
      if (!target.isDead() && target.getHealth() > 0.0) {
         target.setHealth(0.0);
      }

      player.sendMessage(Component.text("You strike from nowhere.", NamedTextColor.LIGHT_PURPLE));
   }
}
