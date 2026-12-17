package com.enigma.mipchicken;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class PacketInputBridge {
    private final MiPChicken plugin;
    private final Map<UUID, InputState> states = new ConcurrentHashMap<>();
    private final Map<UUID, Channel> channels = new ConcurrentHashMap<>();

    PacketInputBridge(MiPChicken plugin) {
        this.plugin = plugin;
    }

    void installForOnlinePlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) ensureInstalled(player);
    }

    void ensureInstalled(Player player) {
        try {
            Object handle = player.getClass().getMethod("getHandle").invoke(player);
            Object packetListener = findFieldValue(handle, "connection");
            Object connection = findFieldValue(packetListener, "connection");
            Object rawChannel = findFieldValue(connection, "channel");
            if (!(rawChannel instanceof Channel channel)) return;
            if (channels.get(player.getUniqueId()) == channel) return;

            channel.eventLoop().execute(() -> {
                if (channel.pipeline().get("mip_chicken_input") != null) {
                    channel.pipeline().remove("mip_chicken_input");
                }
                channel.pipeline().addBefore("packet_handler", "mip_chicken_input", new ChannelDuplexHandler() {
                    @Override
                    public void channelRead(ChannelHandlerContext ctx, Object message) throws Exception {
                        if (message.getClass().getSimpleName().equals("ServerboundPlayerInputPacket")) {
                            readInput(player.getUniqueId(), message);
                        }
                        super.channelRead(ctx, message);
                    }
                });
            });
            channels.put(player.getUniqueId(), channel);
        } catch (ReflectiveOperationException | RuntimeException exception) {
            plugin.getLogger().warning("Could not attach the chicken input listener for " + player.getName()
                    + ": " + exception.getMessage());
        }
    }

    private void readInput(UUID playerId, Object packet) {
        try {
            Method getter = packet.getClass().getMethod("input");
            Object input = getter.invoke(packet);
            states.put(playerId, new InputState(
                    readBoolean(input, "forward"),
                    readBoolean(input, "backward"),
                    readBoolean(input, "left"),
                    readBoolean(input, "right"),
                    readBoolean(input, "jump"),
                    readBoolean(input, "shift"),
                    readBoolean(input, "sprint")
            ));
        } catch (ReflectiveOperationException ignored) {
            // Unknown packet/input mapping: leave the last known state unchanged.
        }
    }

    private boolean readBoolean(Object input, String name) throws ReflectiveOperationException {
        try {
            Method method = input.getClass().getMethod(name);
            return (boolean) method.invoke(input);
        } catch (NoSuchMethodException ignored) {
            Field field = input.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.getBoolean(input);
        }
    }

    InputState get(UUID playerId) {
        return states.get(playerId);
    }

    void remove(Player player) {
        states.remove(player.getUniqueId());
        Channel channel = channels.remove(player.getUniqueId());
        if (channel != null && channel.isOpen()) {
            channel.eventLoop().execute(() -> {
                if (channel.pipeline().get("mip_chicken_input") != null) {
                    channel.pipeline().remove("mip_chicken_input");
                }
            });
        }
    }

    void uninstall() {
        for (Channel channel : channels.values()) {
            if (channel.isOpen()) {
                channel.eventLoop().execute(() -> {
                    if (channel.pipeline().get("mip_chicken_input") != null) {
                        channel.pipeline().remove("mip_chicken_input");
                    }
                });
            }
        }
        channels.clear();
        states.clear();
    }

    private Object findFieldValue(Object instance, String name) throws ReflectiveOperationException {
        Class<?> type = instance.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(instance);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    record InputState(boolean forward, boolean backward, boolean left, boolean right,
                      boolean jump, boolean shift, boolean sprint) { }
}
