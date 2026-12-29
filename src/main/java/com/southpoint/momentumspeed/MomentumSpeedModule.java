package com.southpoint.momentumspeed;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

public final class MomentumSpeedModule implements Listener, CommandExecutor {
   private static final long TICK_PERIOD = 1L;
   private static final double SECONDS_PER_TICK = 0.05;
   private static final double MOVE_THRESHOLD_PER_TICK = 0.01;
   private static final double MOMENTUM_MAX = 100.0;
   private static final double BUILD_RATE_TIER1 = 2.6;
   private static final double BUILD_RATE_TIER2 = 0.94;
   private static final double BUILD_RATE_TIER3 = 0.29;
   private static final double DECAY_RATE = 90.0;
   private static final double VANILLA_CUTOFF = 10.0;
   private static final float BASE_WALK_SPEED = 0.2F;
   private static final float OLD_MAX_WALK_SPEED = 0.42F;
   private static final double SPEED_AT_CUTOFF = 11.8;
   private static final double SPEED_AT_TOP = 300.0;
   private static final double SPEED_CURVE_POWER = 3.3;
   private static final double BASE_STEP_HEIGHT = 0.6;
   private static final double STEP_HEIGHT_TIER1_THRESHOLD = 10.0;
   private static final double STEP_HEIGHT_TIER2_THRESHOLD = 35.0;
   private static final double STEP_HEIGHT_TIER3_THRESHOLD = 50.0;
   private static final double STEP_HEIGHT_TIER1 = 1.05;
   private static final double STEP_HEIGHT_TIER2 = 2.05;
   private static final double STEP_HEIGHT_TIER3 = 3.05;
   private static final double WATER_RUN_CUTOFF = 35.0;
   private static final double TELEPORT_RESET_DISTANCE_SQUARED = 25.0;

   private final JavaPlugin plugin;
   private final Map<UUID, Double> momentum = new HashMap<>();
   private final Map<UUID, Location> lastLocation = new HashMap<>();
   private final Map<UUID, Vector> lastDirection = new HashMap<>();
   private final Set<UUID> grantedPlayers = new HashSet<>();
   private BukkitTask tickTask;
   private boolean guiEnabled = true;
   private File grantedPlayersFile;

   public MomentumSpeedModule(JavaPlugin plugin) {
      this.plugin = plugin;
   }

   public void enable() {
      this.plugin.saveDefaultConfig();
      this.guiEnabled = this.plugin.getConfig().getBoolean("gui.enabled", true);
      this.grantedPlayersFile = new File(this.plugin.getDataFolder(), "granted-players.yml");
      this.loadGrantedPlayers();
      Bukkit.getPluginManager().registerEvents(this, this.plugin);

      PluginCommand cmd = this.plugin.getCommand("momentumspeed");
      if (cmd != null) {
         cmd.setExecutor(this);
      }

      PluginCommand stopCmd = this.plugin.getCommand("momentumstop");
      if (stopCmd != null) {
         stopCmd.setExecutor(this);
      }

      this.tickTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::tick, 1L, 1L);
   }
   private void loadGrantedPlayers() {
      this.grantedPlayers.clear();
      if (this.grantedPlayersFile.exists()) {
         YamlConfiguration data = YamlConfiguration.loadConfiguration(this.grantedPlayersFile);

         for (String raw : data.getStringList("players")) {
            try {
               this.grantedPlayers.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {
            }
         }
      }
   }

   private void saveGrantedPlayers() {
      YamlConfiguration data = new YamlConfiguration();
      List<String> raw = new ArrayList<>();

      for (UUID id : this.grantedPlayers) {
         raw.add(id.toString());
      }

      data.set("players", raw);

      try {
         data.save(this.grantedPlayersFile);
      } catch (IOException e) {
         this.plugin.getLogger().warning("Could not save granted-players.yml: " + e.getMessage());
      }
   }

   public void disable() {
      if (this.tickTask != null) {
         this.tickTask.cancel();
      }

      for (Player player : Bukkit.getOnlinePlayers()) {
         player.setWalkSpeed(0.2F);
         AttributeInstance attribute = player.getAttribute(Attribute.STEP_HEIGHT);
         if (attribute != null) {
            attribute.setBaseValue(0.6);
         }
      }

      this.momentum.clear();
      this.lastLocation.clear();
      this.lastDirection.clear();
   }

   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (command.getName().equalsIgnoreCase("momentumstop")) {
         if (sender instanceof Player player) {
            this.resetMomentum(player);
            player.sendMessage(Component.text("Momentum reset.", NamedTextColor.GRAY));
            return true;
         } else {
            sender.sendMessage(Component.text("Only a player can use this.", NamedTextColor.RED));
            return true;
         }
      } else {
         if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            this.plugin.reloadConfig();
            this.guiEnabled = this.plugin.getConfig().getBoolean("gui.enabled", true);
            sender.sendMessage(Component.text("MomentumSpeed config reloaded.", NamedTextColor.LIGHT_PURPLE));
            return true;
         }

         if (args.length == 2 && (args[0].equalsIgnoreCase("grant") || args[0].equalsIgnoreCase("revoke"))) {
            if (!sender.hasPermission("momentumspeed.admin")) {
               sender.sendMessage(Component.text("You don't have permission to do that.", NamedTextColor.RED));
               return true;
            }

            OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
            if (!target.hasPlayedBefore() && !target.isOnline()) {
               sender.sendMessage(Component.text("That player hasn't been seen on this server before.", NamedTextColor.RED));
               return true;
            }

            boolean granting = args[0].equalsIgnoreCase("grant");
            if (granting) {
               this.grantedPlayers.add(target.getUniqueId());
            } else {
               this.grantedPlayers.remove(target.getUniqueId());
            }

            this.saveGrantedPlayers();
            String name = target.getName() != null ? target.getName() : args[1];
            sender.sendMessage(Component.text((granting ? "Granted" : "Revoked") + " the momentum ability for " + name + ".", NamedTextColor.LIGHT_PURPLE));
            return true;
         } else {
            sender.sendMessage(Component.text("Usage: /momentumspeed reload | grant <player> | revoke <player>", NamedTextColor.GRAY));
            return true;
         }
      }
   }
   private void tick() {
      for (Player player : Bukkit.getOnlinePlayers()) {
         boolean allowed = this.grantedPlayers.contains(player.getUniqueId()) || player.hasPermission("momentumspeed.use");
         if (allowed) {
            boolean flyingInCreative = player.getGameMode() == GameMode.CREATIVE && player.isFlying();
            if (player.getGameMode() != GameMode.SPECTATOR && !flyingInCreative) {
               UUID id = player.getUniqueId();
               Location current = player.getLocation();
               Location previous = this.lastLocation.put(id, current);
               double distance = this.horizontalDistance(previous, current);
               double currentMomentum = this.momentum.getOrDefault(id, 0.0);
               boolean moving = distance > 0.01;
               if (moving) {
                  double forwardness = Math.max(0.0, this.forwardness(previous, current, player));
                  double buildMultiplier = 0.1 + 0.9 * forwardness;
                  currentMomentum = Math.min(100.0, currentMomentum + this.buildRateFor(currentMomentum) * buildMultiplier * 0.05);
               } else {
                  currentMomentum = Math.max(0.0, currentMomentum - 4.5);
               }

               this.momentum.put(id, currentMomentum);
               this.applySpeed(player, id, current, previous, currentMomentum);
               this.applyStepHeight(player, currentMomentum);
               this.applyWaterWalking(player, current, currentMomentum);
               this.sendMeter(player, currentMomentum);
            }
         }
      }
   }

   private double forwardness(Location previous, Location current, Player player) {
      if (previous != null && previous.getWorld() != null && previous.getWorld().equals(current.getWorld())) {
         Vector delta = current.toVector().subtract(previous.toVector());
         delta.setY(0);
         if (delta.lengthSquared() < 1.0E-6) {
            return 0.0;
         }

         delta.normalize();
         Vector facing = player.getLocation().getDirection().clone();
         facing.setY(0);
         if (facing.lengthSquared() < 1.0E-6) {
            return 1.0;
         }

         facing.normalize();
         return delta.dot(facing);
      } else {
         return 1.0;
      }
   }

   private double buildRateFor(double currentMomentum) {
      if (currentMomentum < 30.0) {
         return 2.6;
      } else {
         return currentMomentum < 60.0 ? 0.94 : 0.29;
      }
   }

   private void applySpeed(Player player, UUID id, Location current, Location previous, double currentMomentum) {
      if (currentMomentum <= 10.0) {
         float speed = 0.2F + (float)(0.21999998F * (currentMomentum / 10.0));
         player.setWalkSpeed(speed);
         this.lastDirection.remove(id);
      } else {
         player.setWalkSpeed(0.42F);
         Vector direction = this.directionOf(previous, current, player);
         if (direction.lengthSquared() > 1.0E-6) {
            this.lastDirection.put(id, direction);
         } else {
            direction = this.lastDirection.getOrDefault(id, new Vector(0, 0, 0));
         }

         if (!(direction.lengthSquared() < 1.0E-6)) {
            double progress = (currentMomentum - 10.0) / 90.0;
            double blocksPerSecond = 11.8 + 288.2 * Math.pow(progress, 3.3);
            double blocksPerTick = blocksPerSecond * 0.05;
            Vector boosted = direction.clone().multiply(blocksPerTick);
            boosted.setY(player.getVelocity().getY());
            player.setVelocity(boosted);
         }
      }
   }

   private void applyStepHeight(Player player, double currentMomentum) {
      AttributeInstance attribute = player.getAttribute(Attribute.STEP_HEIGHT);
      if (attribute != null) {
         double target;
         if (currentMomentum >= 50.0) {
            target = 3.05;
         } else if (currentMomentum >= 35.0) {
            target = 2.05;
         } else if (currentMomentum >= 10.0) {
            target = 1.05;
         } else {
            target = 0.6;
         }

         attribute.setBaseValue(target);
      }
   }

   private void applyWaterWalking(Player player, Location current, double currentMomentum) {
      if (!(currentMomentum < 35.0)) {
         if (current.getBlock().getType() == Material.WATER) {
            double surfaceY = Math.floor(current.getY()) + 1.0;
            Vector velocity = player.getVelocity();
            if (current.getY() < surfaceY) {
               velocity.setY(Math.max(velocity.getY(), 0.4));
               player.setVelocity(velocity);
            } else if (velocity.getY() < 0.0) {
               velocity.setY(0);
               player.setVelocity(velocity);
            }

            player.setFallDistance(0.0F);
         }
      }
   }

   private Vector directionOf(Location previous, Location current, Player player) {
      if (previous != null && previous.getWorld() != null && previous.getWorld().equals(current.getWorld())) {
         Vector delta = current.toVector().subtract(previous.toVector());
         delta.setY(0);
         if (delta.lengthSquared() > 1.0E-6) {
            return delta.normalize();
         }
      }

      Vector facing = player.getLocation().getDirection();
      facing.setY(0);
      return facing.lengthSquared() > 1.0E-6 ? facing.normalize() : new Vector(0, 0, 0);
   }

   private void sendMeter(Player player, double value) {
      if (this.guiEnabled) {
         int filled = (int)Math.round(value / 100.0 * 10.0);
         StringBuilder bar = new StringBuilder();

         for (int i = 0; i < 10; i++) {
            bar.append((char)(i < filled ? '█' : '░'));
         }

         NamedTextColor color = value >= 80.0 ? NamedTextColor.LIGHT_PURPLE : (value >= 40.0 ? NamedTextColor.AQUA : NamedTextColor.GRAY);
         player.sendActionBar(
            ((TextComponent)Component.text("Momentum ", NamedTextColor.WHITE).append(Component.text(bar.toString(), color)))
               .append(Component.text(" " + Math.round(value) + "%", NamedTextColor.WHITE))
         );
      }
   }

   private double horizontalDistance(Location from, Location to) {
      if (from == null || to == null) {
         return 0.0;
      }

      if (from.getWorld() != null && to.getWorld() != null) {
         if (!from.getWorld().equals(to.getWorld())) {
            return 0.0;
         }

         double dx = to.getX() - from.getX();
         double dz = to.getZ() - from.getZ();
         return Math.sqrt(dx * dx + dz * dz);
      } else {
         return 0.0;
      }
   }

   @EventHandler
   public void onTeleport(PlayerTeleportEvent event) {
      UUID id = event.getPlayer().getUniqueId();
      Location from = event.getFrom();
      Location to = event.getTo();
      if (to != null && from.getWorld() != null && to.getWorld() != null && from.getWorld().equals(to.getWorld()) && from.distanceSquared(to) < 25.0) {
         this.lastLocation.put(id, to);
      } else {
         this.momentum.put(id, 0.0);
         this.lastLocation.put(id, to != null ? to : event.getPlayer().getLocation());
         this.lastDirection.remove(id);
      }
   }

   @EventHandler
   public void onSwapHands(PlayerSwapHandItemsEvent event) {
      Player player = event.getPlayer();
      if (player.isSneaking()) {
         this.resetMomentum(player);
         player.sendMessage(Component.text("Momentum reset.", NamedTextColor.GRAY));
      }
   }

   private void resetMomentum(Player player) {
      UUID id = player.getUniqueId();
      this.momentum.put(id, 0.0);
      this.lastDirection.remove(id);
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      Player player = event.getPlayer();
      UUID id = player.getUniqueId();
      this.momentum.remove(id);
      this.lastLocation.remove(id);
      this.lastDirection.remove(id);
      AttributeInstance attribute = player.getAttribute(Attribute.STEP_HEIGHT);
      if (attribute != null) {
         attribute.setBaseValue(0.6);
      }
   }
}
