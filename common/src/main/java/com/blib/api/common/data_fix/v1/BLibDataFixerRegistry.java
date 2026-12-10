package com.blib.api.common.data_fix.v1;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

public class BLibDataFixerRegistry {

    /**
     * Keyed by the (registry, id) pair itself. It used to be keyed by a 32-bit hash of the two, so a missing id with
     * the same hash as a registered one was silently turned into that fix's target.
     */
    private static final Map<Key, Entry> DATA_FIXER_KEY_TO_ENTRY = new HashMap<>();

    private record Key(
        ResourceLocation registry,
        ResourceLocation from
    ) {}

    public static void register(Entry entry) {
        DATA_FIXER_KEY_TO_ENTRY.put(new Key(entry.registryResourceLocation(), entry.from()), entry);
    }

    public static @Nullable ResourceLocation getFixedValueInRegistry(
        ResourceLocation registryResourceLocation,
        @Nullable ResourceLocation resourceLocation
    ) {
        if (resourceLocation == null) {
            return null;
        }

        var entry = DATA_FIXER_KEY_TO_ENTRY.get(new Key(registryResourceLocation, resourceLocation));

        return entry == null ? null : entry.to();
    }

    public sealed interface Entry {

        ResourceLocation registryResourceLocation();

        ResourceLocation from();

        ResourceLocation to();

        record Direct(
            Registry<?> registry,
            ResourceLocation from,
            ResourceLocation to
        ) implements Entry {

            @Override
            public ResourceLocation registryResourceLocation() {
                return registry.key().location();
            }
        }

        record Resource(
            ResourceLocation registryResourceLocation,
            ResourceLocation from,
            ResourceLocation to
        ) implements Entry {

            public Resource(
                ResourceKey<? extends Registry<?>> registryResourceKey,
                ResourceLocation from,
                ResourceLocation to
            ) {
                this(registryResourceKey.location(), from, to);
            }
        }
    }
}
