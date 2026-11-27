package dev.masterball.api.client.images;

import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.RepositorySource;

/** Adds the API's image pack to the client's resource pack list, required and always enabled. */
public final class ImagePackProvider implements RepositorySource {
    public static final String ID = "masterball_images";

    @Override
    public void loadPacks(Consumer<Pack> consumer) {
        PackLocationInfo info = new PackLocationInfo(ID, Component.translatable("masterball.images.pack_name"), PackSource.BUILT_IN, Optional.empty());
        Pack.ResourcesSupplier factory = new Pack.ResourcesSupplier() {
            @Override
            public PackResources openPrimary(PackLocationInfo i) { return new ImageResourcePack(i); }

            @Override
            public PackResources openFull(PackLocationInfo i, Pack.Metadata metadata) { return new ImageResourcePack(i); }
        };
        Pack profile = Pack.readMetaAndCreate(info, factory, PackType.CLIENT_RESOURCES,
                new PackSelectionConfig(true, Pack.Position.TOP, false));
        if (profile != null) consumer.accept(profile);
    }
}
