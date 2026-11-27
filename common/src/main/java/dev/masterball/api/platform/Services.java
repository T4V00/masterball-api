package dev.masterball.api.platform;

import java.util.ServiceLoader;

/** Finds the loader-specific implementation of a platform interface (META-INF/services in the fabric / neoforge jar). */
final class Services {
    private Services() {}

    static <T> T load(Class<T> type) {
        return ServiceLoader.load(type, type.getClassLoader()).findFirst()
                .orElseThrow(() -> new IllegalStateException("No " + type.getSimpleName() + " implementation for this mod loader"));
    }
}
