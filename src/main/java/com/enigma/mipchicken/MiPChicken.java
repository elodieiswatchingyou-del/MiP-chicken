package com.enigma.mipchicken;

import org.bukkit.Bukkit;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class MiPChicken extends JavaPlugin implements Listener {
    private final Map<UUID, Boolean> previousAi = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> riderByChicken = new ConcurrentHashMap<>();
    private PacketInputBridge inputBridge;
    private BukkitTask movementTask;

    @Override
    public void onEnable() {
        inputBridge = new PacketInputBridge(this);
        Bukkit.getPluginManager().registerEvents(this, this);
        inputBridge.installForOnlinePlayers();
        movementTask = Bukkit.getScheduler().runTaskTimer(this, this::tickMounts, 1L, 1L);
        getLogger().info("MiPChicken enabled.");
    }

    @Override
    public void onDisable() {
        if (movementTask != null) movementTask.cancel();
        for (Entity entity : Bukkit.getWorlds().stream()
                .flatMap(world -> world.getEntities().stream()).toList()) {
            if (entity instanceof Chicken chicken && riderByChicken.containsKey(chicken.getUniqueId())) {
                restoreChicken(chicken);
                chicken.eject();
            }
        }
        if (inputBridge != null) inputBridge.uninstall();
    }

    @EventHandler
    public void onChickenInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof Chicken chicken)) return;
        Player player = event.getPlayer();
        if (player.isInsideVehicle()) return;
        if (!chicken.getPassengers().isEmpty()) return;
        if (riderByChicken.containsKey(chicken.getUniqueId())) return;

        event.setCancelled(true);
        previousAi.put(chicken.getUniqueId(), chicken.hasAI());
        riderByChicken.put(chicken.getUniqueId(), player.getUniqueId());
        chicken.setAI(false);
        chicken.setTarget(null);
        chicken.addPassenger(player);
        inputBridge.ensureInstalled(player);
        player.sendMessage("§eYou are now riding a chicken! §7WASD to move, Space to jump, Shift to dismount.");
    }

    @EventHandler
    public void onDismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        if (!(event.getDismounted() instanceof Chicken chicken)) return;
        Bukkit.getScheduler().runTask(this, () -> restoreChicken(chicken));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player.getVehicle() instanceof Chicken chicken) {
            chicken.removePassenger(player);
            restoreChicken(chicken);
        }
        inputBridge.remove(player);
    }

    private void tickMounts() {
        for (Map.Entry<UUID, UUID> entry : riderByChicken.entrySet()) {
            Entity entity = Bukkit.getEntity(entry.getKey());
            Player rider = Bukkit.getPlayer(entry.getValue());
            if (!(entity instanceof Chicken chicken) || rider == null || !rider.isOnline()
                    || rider.getVehicle() != chicken || !chicken.isValid()) {
                if (entity instanceof Chicken chicken) restoreChicken(chicken);
                else riderByChicken.remove(entry.getKey());
                continue;
            }
            PacketInputBridge.InputState input = inputBridge.get(rider.getUniqueId());
            if (input == null) continue;

            float forward = (input.forward() ? 1.0f : 0.0f) - (input.backward() ? 1.0f : 0.0f);
            float strafe = (input.left() ? 1.0f : 0.0f) - (input.right() ? 1.0f : 0.0f);
            float yaw = (float) Math.toRadians(rider.getLocation().getYaw());
            double speed = input.sprint() ? 0.32 : 0.22;

            double x = -Math.sin(yaw) * forward + Math.cos(yaw) * strafe;
            double z = Math.cos(yaw) * forward + Math.sin(yaw) * strafe;
            double length = Math.sqrt(x * x + z * z);
            if (length > 1.0) {
                x /= length;
                z /= length;
            }

            double y = chicken.getVelocity().getY();
            if (input.jump() && chicken.isOnGround()) y = 0.42;
            chicken.setVelocity(new org.bukkit.util.Vector(x * speed, y, z * speed));
            chicken.setRotation(rider.getLocation().getYaw(), 0.0f);
        }
    }

    private void restoreChicken(Chicken chicken) {
        UUID id = chicken.getUniqueId();
        Boolean oldAi = previousAi.remove(id);
        if (oldAi != null && chicken.isValid()) chicken.setAI(oldAi);
        riderByChicken.remove(id);
    }
}
