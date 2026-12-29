package com.southpoint.ghostspear;

import org.bukkit.entity.ArmorStand;
import org.bukkit.scheduler.BukkitTask;

public class GhostState {
   private final ArmorStand vessel;
   private final BukkitTask timeoutTask;

   public GhostState(ArmorStand vessel, BukkitTask timeoutTask) {
      this.vessel = vessel;
      this.timeoutTask = timeoutTask;
   }

   public ArmorStand getVessel() {
      return this.vessel;
   }

   public BukkitTask getTimeoutTask() {
      return this.timeoutTask;
   }
}
