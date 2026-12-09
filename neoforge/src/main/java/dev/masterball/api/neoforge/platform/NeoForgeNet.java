package dev.masterball.api.neoforge.platform;

import dev.masterball.api.MasterballApi;
import dev.masterball.api.platform.Net;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Payload types are collected while mods initialize and registered all at once in {@link RegisterPayloadHandlersEvent}
 * (NeoForge locks the network registry right after it). Handlers are looked up when a payload arrives, so they can be
 * added later (client handlers are added from the client init).
 */
public final class NeoForgeNet implements Net {
    private record Declared(StreamCodec<? super RegistryFriendlyByteBuf, ? extends CustomPacketPayload> codec, boolean s2c, boolean c2s) {}

    private static final Map<CustomPacketPayload.Type<?>, Declared> DECLARED = new LinkedHashMap<>();
    private static final Map<CustomPacketPayload.Type<?>, BiConsumer<CustomPacketPayload, ServerPlayer>> SERVER_HANDLERS = new ConcurrentHashMap<>();
    /** Filled by NeoForgeClientPlatform.receive (kept here so a dedicated server never loads client classes). */
    static final Map<CustomPacketPayload.Type<?>, Consumer<CustomPacketPayload>> CLIENT_HANDLERS = new ConcurrentHashMap<>();
    private static boolean registered;

    /** Called by the mod constructor. */
    public static void registerListeners(IEventBus modBus) {
        modBus.addListener(RegisterPayloadHandlersEvent.class, NeoForgeNet::onRegisterPayloads);
    }

    private static synchronized void declare(CustomPacketPayload.Type<?> type, StreamCodec<? super RegistryFriendlyByteBuf, ? extends CustomPacketPayload> codec,
                                             boolean s2c) {
        if (registered)
            throw new IllegalStateException("Payload " + type.id() + " declared too late: NeoForge's payload registration (RegisterPayloadHandlersEvent) "
                    + "already happened. Declare payloads during mod initialization.");
        Declared old = DECLARED.get(type);
        DECLARED.put(type, new Declared(codec, s2c || (old != null && old.s2c()), !s2c || (old != null && old.c2s())));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static synchronized void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        registered = true;
        // optional: like Fabric, a side without the payload can still connect (canSend() is false); handlers run on the main thread
        PayloadRegistrar registrar = event.registrar("1").optional();
        for (Map.Entry<CustomPacketPayload.Type<?>, Declared> e : DECLARED.entrySet()) {
            CustomPacketPayload.Type type = e.getKey();
            StreamCodec codec = e.getValue().codec();
            boolean s2c = e.getValue().s2c(), c2s = e.getValue().c2s();
            if (s2c && c2s) registrar.playBidirectional(type, codec, NeoForgeNet::handle);
            else if (s2c) registrar.playToClient(type, codec, NeoForgeNet::handle);
            else registrar.playToServer(type, codec, NeoForgeNet::handle);
        }
        MasterballApi.LOGGER.debug("Registered {} payload types", DECLARED.size());
    }

    private static void handle(CustomPacketPayload payload, IPayloadContext ctx) {
        if (ctx.flow().isServerbound()) {
            BiConsumer<CustomPacketPayload, ServerPlayer> h = SERVER_HANDLERS.get(payload.type());
            if (h != null && ctx.player() instanceof ServerPlayer player) h.accept(payload, player);
        } else {
            Consumer<CustomPacketPayload> h = CLIENT_HANDLERS.get(payload.type());
            if (h != null) h.accept(payload);
        }
    }

    @Override
    public <T extends CustomPacketPayload> void s2c(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec) {
        declare(type, codec, true);
    }

    @Override
    public <T extends CustomPacketPayload> void c2s(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec) {
        declare(type, codec, false);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, BiConsumer<T, ServerPlayer> handler) {
        SERVER_HANDLERS.put(type, (payload, player) -> handler.accept((T) payload, player));
    }

    /**
     * 0.4.1: skips players that cannot receive the payload (fake players of Create deployers, ComputerCraft turtles...,
     * or a client without this mod's channel) instead of throwing on the server thread.
     */
    @Override
    public void send(ServerPlayer player, CustomPacketPayload payload) {
        if (canSend(player, payload.type())) PacketDistributor.sendToPlayer(player, payload);
    }

    @Override
    public boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type) {
        // 0.4.1: fake players have no real connection, and hasChannel() threw a NullPointerException for them
        if (player instanceof FakePlayer || player.connection == null) return false;
        try {
            return player.connection.hasChannel(type);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
