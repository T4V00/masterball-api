package dev.masterball.api.platform;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.BiConsumer;

/**
 * Custom packets. Every payload type is declared once, during mod initialization (on both sides):
 * {@link #s2c} for server → client (the client handler is added with {@link ClientPlatform#receive}),
 * {@link #c2s} for client → server (its server handler is added with {@link #receive}, or passed directly).
 * Handlers run on the server / client thread.
 */
public interface Net {
    Net INSTANCE = Services.load(Net.class);

    <T extends CustomPacketPayload> void s2c(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec);

    <T extends CustomPacketPayload> void c2s(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec);

    /** Server handler of a client → server payload declared with {@link #c2s} (one handler per type). */
    <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, BiConsumer<T, ServerPlayer> handler);

    default <T extends CustomPacketPayload> void c2s(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
                                                     BiConsumer<T, ServerPlayer> handler) {
        c2s(type, codec);
        receive(type, handler);
    }

    void send(ServerPlayer player, CustomPacketPayload payload);

    /** Whether that player's client knows the payload (false for vanilla clients or other mod versions). */
    boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type);
}
