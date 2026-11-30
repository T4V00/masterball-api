package dev.masterball.api.client.images;

import com.mojang.blaze3d.platform.NativeImage;
import dev.masterball.api.MasterballApi;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.resources.IoSupplier;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Optional;
import java.util.Set;

/**
 * Virtual resource pack (always enabled) that serves the card and pack images:
 * masterball:textures/cards/&lt;set&gt;/&lt;leaf&gt;.png and masterball:textures/packs/&lt;set&gt;/&lt;file&gt;.png, read from
 * {@link ImageSources}. If an image is missing, nothing is served (so whoever requests it can draw their own substitute;
 * the item uses the card back, see CardTextures).
 *
 * <p>Images taller than {@link #MAX_HEIGHT} are downscaled on load: on screen a card almost never exceeds
 * that height, and this way each texture takes ~4 times less video memory.
 */
public final class ImageResourcePack implements PackResources {
    public static final int MAX_HEIGHT = 512;
    /**
     * When true the pack also serves (and lists) one item model per card / pack,
     * assets/masterball/models/item/&lt;item path&gt;.json = {"parent": card_template / pack_template}.
     * Only the NeoForge client sets it (it has no model loading plugin); on Fabric a ModelLoadingPlugin does the same job.
     */
    public static volatile boolean serveItemModels;
    private static final String MODELS_PREFIX = "models/item/";
    private final PackLocationInfo info;

    public ImageResourcePack(PackLocationInfo info) {
        this.info = info;
    }

    @Nullable
    @Override
    public IoSupplier<InputStream> getRootResource(String... segments) {
        return null;
    }

    /**
     * Image-folder subfolder and file that replace the jar's card back (masterball:textures/misc/card_back.png).
     * In the downloaded art pack (resourcepacks/PKMNTCGART) the back is at textures/misc/card_back.png instead (ImageSources).
     */
    public static final String BACK_FOLDER = "back of cards", BACK_FILE = "card_back.png";

    /** "cards" or "packs" and the relative path, or null if the id is not an API image. */
    @Nullable
    public static String[] split(ResourceLocation id) {
        if (!MasterballApi.MOD_ID.equals(id.getNamespace())) return null;
        String p = id.getPath();
        // the player's own card back, if they put one in <image folder>/back of cards/card_back.png
        if (p.equals("textures/misc/card_back.png")) return new String[]{BACK_FOLDER, BACK_FILE};
        String kind = p.startsWith("textures/cards/") ? "cards" : p.startsWith("textures/packs/") ? "packs" : null;
        if (kind == null || !p.endsWith(".png")) return null;
        return new String[]{kind, p.substring(("textures/" + kind + "/").length())};
    }

    @Nullable
    @Override
    public IoSupplier<InputStream> getResource(PackType type, ResourceLocation id) {
        if (type != PackType.CLIENT_RESOURCES) return null;
        if (serveItemModels) {
            byte[] model = itemModel(id);
            if (model != null) return () -> new ByteArrayInputStream(model);
        }
        String[] k = split(id);
        if (k == null) return null;
        // card art mode: in "original" mode card faces are generated and the jar's own back is used
        if (!dev.masterball.api.client.art.CardArt.serves(k[0])) {
            if ("cards".equals(k[0])) {
                if (!dev.masterball.api.client.art.OriginalArt.known(k[1])) return null; // as OriginalArt.supplier
                return () -> {
                    byte[] png = dev.masterball.api.client.art.OriginalArt.png(k[1]);
                    CardTextures.noteSize(id, png); // texture budget (CardTextures)
                    return new ByteArrayInputStream(png);
                };
            }
            // serve the jar's back explicitly: if the player enabled resourcepacks/PKMNTCGART in the resource pack menu,
            // its official back must not show up in original mode
            return BACK_FOLDER.equals(k[0]) ? jarBack() : null;
        }
        if (ImageSources.find(k[0], k[1]) == null) return null;
        return () -> {
            byte[] png = load(k[0], k[1]);
            CardTextures.noteSize(id, png); // texture budget (CardTextures)
            return new ByteArrayInputStream(png);
        };
    }

    /** The card back shipped in the API jar. */
    @Nullable
    private static IoSupplier<InputStream> jarBack() {
        return dev.masterball.api.platform.Platform.INSTANCE.modFile(MasterballApi.MOD_ID, "assets/" + MasterballApi.MOD_ID + "/textures/misc/card_back.png")
                .map(IoSupplier::create).orElse(null);
    }

    /**
     * Ready-to-use PNG bytes: the downscaled version saved on disk (&lt;game&gt;/masterball/cache/512) or, the first
     * time, the original downscaled and saved. This way each image is only processed once (ImagePrewarmer prepares them in
     * the background when the game starts).
     */
    static byte[] load(String kind, String rel) throws java.io.IOException {
        java.nio.file.Path cached = ImageSources.cachedPath(kind, rel);
        java.nio.file.Path srcFile = ImageSources.findFile(kind, rel);
        if (java.nio.file.Files.isRegularFile(cached) && (srcFile == null
                || java.nio.file.Files.getLastModifiedTime(cached).compareTo(java.nio.file.Files.getLastModifiedTime(srcFile)) >= 0))
            return java.nio.file.Files.readAllBytes(cached);
        IoSupplier<InputStream> found = ImageSources.find(kind, rel);
        if (found == null) throw new java.io.FileNotFoundException(kind + "/" + rel);
        byte[] png;
        try (InputStream in = found.get()) {
            png = in.readAllBytes();
        }
        byte[] out = shrink(png);
        if (out != png) {
            try {
                java.nio.file.Files.createDirectories(cached.getParent());
                java.nio.file.Path tmp = cached.resolveSibling(cached.getFileName() + "." + Thread.currentThread().getId() + ".tmp");
                java.nio.file.Files.write(tmp, out);
                java.nio.file.Files.move(tmp, cached, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception ignored) {} // works without the cache too
        }
        return out;
    }

    /** Downscales the image to MAX_HEIGHT tall if it is taller (reads the height from the PNG header without decoding). */
    static byte[] shrink(byte[] png) {
        if (png.length < 24 || png[1] != 'P' || png[2] != 'N' || png[3] != 'G') return png;
        int h = ((png[20] & 0xFF) << 24) | ((png[21] & 0xFF) << 16) | ((png[22] & 0xFF) << 8) | (png[23] & 0xFF);
        if (h <= MAX_HEIGHT) return png;
        // read(InputStream) copies the bytes to native heap memory; read(byte[]) puts them on the LWJGL stack
        // (64 KB) and a 250 KB image overflows it ("Out of stack space")
        try (NativeImage src = NativeImage.read(new ByteArrayInputStream(png))) {
            int w = Math.max(1, Math.round(src.getWidth() * (float) MAX_HEIGHT / src.getHeight()));
            try (NativeImage dst = new NativeImage(w, MAX_HEIGHT, false)) {
                src.resizeSubRectTo(0, 0, src.getWidth(), src.getHeight(), dst);
                return dst.asByteArray();
            }
        } catch (Exception e) {
            return png; // if anything fails, the original image
        }
    }

    @Override
    public void listResources(PackType type, String namespace, String prefix, ResourceOutput consumer) {
        // images are requested one by one (TextureManager), no need to list them.
        // Item models must be listed though: the model bakery only loads the model files it finds by listing "models".
        if (!serveItemModels || type != PackType.CLIENT_RESOURCES || !MasterballApi.MOD_ID.equals(namespace)) return;
        String dir = prefix.endsWith("/") ? prefix : prefix + "/";
        if (!MODELS_PREFIX.startsWith(dir) && !dir.startsWith(MODELS_PREFIX)) return;
        for (java.util.List<net.minecraft.world.item.Item> items : java.util.List.of(dev.masterball.api.item.CardItems.cards(),
                dev.masterball.api.item.CardItems.packs())) {
            for (net.minecraft.world.item.Item item : items) {
                ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item);
                ResourceLocation file = ResourceLocation.fromNamespaceAndPath(key.getNamespace(), MODELS_PREFIX + key.getPath() + ".json");
                if (!file.getPath().startsWith(dir)) continue;
                byte[] model = itemModel(file);
                if (model != null) consumer.accept(file, () -> new ByteArrayInputStream(model));
            }
        }
    }

    /** The generated item model JSON for a card / pack model file id, or null if the id is not one. */
    @Nullable
    private static byte[] itemModel(ResourceLocation file) {
        if (!MasterballApi.MOD_ID.equals(file.getNamespace())) return null;
        String p = file.getPath();
        if (!p.startsWith(MODELS_PREFIX) || !p.endsWith(".json")) return null;
        ResourceLocation item = ResourceLocation.fromNamespaceAndPath(file.getNamespace(), p.substring(MODELS_PREFIX.length(), p.length() - 5));
        String parent = dev.masterball.api.card.CardInfo.isCard(item) ? "masterball:item/card_template"
                : dev.masterball.api.card.CardInfo.packTier(item) >= 0 ? "masterball:item/pack_template" : null;
        if (parent == null) return null;
        return ("{\"parent\":\"" + parent + "\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        return type == PackType.CLIENT_RESOURCES ? Set.of(MasterballApi.MOD_ID) : Set.of();
    }

    @SuppressWarnings("unchecked")
    @Nullable
    @Override
    public <T> T getMetadataSection(MetadataSectionSerializer<T> reader) {
        if (reader == PackMetadataSection.TYPE)
            return (T) new PackMetadataSection(Component.translatable("masterball.images.pack_description"),
                    SharedConstants.getCurrentVersion().getPackVersion(PackType.CLIENT_RESOURCES), Optional.empty());
        return null;
    }

    @Override
    public PackLocationInfo location() {
        return info;
    }

    @Override
    public void close() {}
}
