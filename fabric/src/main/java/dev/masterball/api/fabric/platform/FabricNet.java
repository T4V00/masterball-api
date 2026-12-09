package dev.masterball.api.fabric.platform;

import dev.masterball.api.platform.Net;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.BiConsumer;

public final class FabricNet implements Net {
    @Override
    public <T extends CustomPacketPayload> void s2c(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec) {
        PayloadTypeRegistry.playS2C().register(type, codec);
    }

    @Override
    public <T extends CustomPacketPayload> void c2s(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec) {
        PayloadTypeRegistry.playC2S().register(type, codec);
    }

    @Override
    public <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, BiConsumer<T, ServerPlayer> handler) {
        // Fabric already calls play receivers on the server thread
        ServerPlayNetworking.registerGlobalReceiver(type, (payload, ctx) -> handler.accept(payload, ctx.player()));
    }

    @Override public void send(ServerPlayer player, CustomPacketPayload payload) { ServerPlayNetworking.send(player, payload); }

    @Override
    public boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type) {
        // 0.4.1: fake players (Create deployers, turtles...) may have no real connection
        if (player.connection == null) return false;
        try {
            return ServerPlayNetworking.canSend(player, type);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
