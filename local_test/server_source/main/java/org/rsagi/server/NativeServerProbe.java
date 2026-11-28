package org.rsagi.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.item.ItemStack;

/** Organizer-private test evidence. Never delivered to an agent observation channel. */
final class NativeServerProbe {
    private NativeServerProbe() {}

    static Map<String, Object> snapshot(MinecraftServer server) {
        List<Object> worlds = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            List<Object> entities = new ArrayList<>();
            for (Entity entity : level.getAllEntities()) {
                Map<String, Object> state = new LinkedHashMap<>();
                state.put("uuid", entity.getUUID().toString());
                state.put("type", BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
                state.put("position", List.of(entity.getX(), entity.getY(), entity.getZ()));
                state.put("velocity", List.of(entity.getDeltaMovement().x, entity.getDeltaMovement().y, entity.getDeltaMovement().z));
                state.put("age", entity.tickCount);
                if (entity instanceof EnderDragon dragon) {
                    state.put("health", dragon.getHealth());
                    state.put("deathTime", dragon.dragonDeathTime);
                }
                entities.add(state);
            }
            worlds.add(Map.of("dimension", level.dimension().identifier().toString(),
                    "gameTime", level.getGameTime(), "defaultClockTime", level.getDefaultClockTime(), "entities", entities));
        }
        List<Object> players = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            List<Object> inventory = new ArrayList<>();
            for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
                ItemStack item = player.getInventory().getItem(slot);
                if (!item.isEmpty()) inventory.add(Map.of("slot", slot, "item",
                        BuiltInRegistries.ITEM.getKey(item.getItem()).toString(), "count", item.getCount()));
            }
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("uuid", player.getUUID().toString());
            state.put("name", player.getName().getString());
            state.put("dimension", player.level().dimension().identifier().toString());
            state.put("position", List.of(player.getX(), player.getY(), player.getZ()));
            state.put("view", List.of(player.getYRot(), player.getXRot()));
            state.put("velocity", List.of(player.getDeltaMovement().x, player.getDeltaMovement().y, player.getDeltaMovement().z));
            state.put("health", player.getHealth());
            state.put("food", player.getFoodData().getFoodLevel());
            state.put("age", player.tickCount);
            state.put("inventory", inventory);
            players.add(state);
        }
        return Map.of("nativeTick", server.getTickCount(), "worlds", worlds, "players", players);
    }
}
