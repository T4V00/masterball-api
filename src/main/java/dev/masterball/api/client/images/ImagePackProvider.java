package dev.masterball.api.client.images;

import net.minecraft.resource.ResourcePack;
import net.minecraft.resource.ResourcePackInfo;
import net.minecraft.resource.ResourcePackPosition;
import net.minecraft.resource.ResourcePackProfile;
import net.minecraft.resource.ResourcePackProvider;
import net.minecraft.resource.ResourcePackSource;
import net.minecraft.resource.ResourceType;
import net.minecraft.text.Text;

import java.util.Optional;
import java.util.function.Consumer;

/** Adds the API's image pack to the client's resource pack list, required and always enabled. */
public final class ImagePackProvider implements ResourcePackProvider {
    public static final String ID = "masterball_images";

    @Override
    public void register(Consumer<ResourcePackProfile> consumer) {
        ResourcePackInfo info = new ResourcePackInfo(ID, Text.translatable("masterball.images.pack_name"), ResourcePackSource.BUILTIN, Optional.empty());
        ResourcePackProfile.PackFactory factory = new ResourcePackProfile.PackFactory() {
            @Override
            public ResourcePack open(ResourcePackInfo i) { return new ImageResourcePack(i); }

            @Override
            public ResourcePack openWithOverlays(ResourcePackInfo i, ResourcePackProfile.Metadata metadata) { return new ImageResourcePack(i); }
        };
        ResourcePackProfile profile = ResourcePackProfile.create(info, factory, ResourceType.CLIENT_RESOURCES,
                new ResourcePackPosition(true, ResourcePackProfile.InsertionPosition.TOP, false));
        if (profile != null) consumer.accept(profile);
    }
}
