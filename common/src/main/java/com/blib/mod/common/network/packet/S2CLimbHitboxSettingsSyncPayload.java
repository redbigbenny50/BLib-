package com.blib.mod.common.network.packet;

import com.google.gson.JsonParser;
import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import com.mojang.serialization.JsonOps;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.blib.api.common.codec.v1.BLibCodecs;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxSettings;
import com.blib.mod.BLib;

/**
 * Nov 28 - server to client: every {@code blib_hitboxes} data file. They are data-pack files, which only the server
 * reads; a player's game needs them too, because it is the player's own game that collides the player with solid and
 * platform limbs (see LimbHitboxColliders) - and with them the F3+B overlay shows the server's real tags. Sent when a
 * player joins and after a data-pack reload. Each limb travels as the same small JSON object it has in the file.
 */
public record S2CLimbHitboxSettingsSyncPayload(List<Entry> entries) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("limb_hitbox_settings_sync");

    public static final Type<S2CLimbHitboxSettingsSyncPayload> TYPE = new Type<>(PAYLOAD_ID);

    public record Entry(
        ResourceLocation model,
        String limb,
        String json
    ) {

        public static final StreamCodec<Entry> CODEC = RecordStreamCodec.of(
            BLibCodecs.Stream.RESOURCE_LOCATION,
            Entry::model,
            StreamCodecs.STRING_UTF8,
            Entry::limb,
            StreamCodecs.STRING_UTF8,
            Entry::json,
            Entry::new
        );
    }

    public static final StreamCodec<S2CLimbHitboxSettingsSyncPayload> CODEC = RecordStreamCodec.of(
        Entry.CODEC.asList(),
        S2CLimbHitboxSettingsSyncPayload::entries,
        S2CLimbHitboxSettingsSyncPayload::new
    );

    public static S2CLimbHitboxSettingsSyncPayload of(Map<ResourceLocation, Map<String, LimbHitboxSettings>> files) {
        var entries = new ArrayList<Entry>();

        for (var file : files.entrySet()) {
            for (var limb : file.getValue().entrySet()) {
                LimbHitboxSettings.CODEC.encodeStart(JsonOps.INSTANCE, limb.getValue())
                    .result()
                    .ifPresent(json -> entries.add(new Entry(file.getKey(), limb.getKey(), json.toString())));
            }
        }

        return new S2CLimbHitboxSettingsSyncPayload(entries);
    }

    /** The files this payload carries. A limb whose JSON does not read is left out, never an error. */
    public Map<ResourceLocation, Map<String, LimbHitboxSettings>> toFiles() {
        var files = new LinkedHashMap<ResourceLocation, Map<String, LimbHitboxSettings>>();

        for (var entry : entries) {
            try {
                LimbHitboxSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(entry.json()))
                    .result()
                    .ifPresent(
                        settings -> files.computeIfAbsent(entry.model(), ignored -> new LinkedHashMap<>()).put(entry.limb(), settings)
                    );
            } catch (RuntimeException ignored) {
                // a limb that does not read keeps the mod's own numbers
            }
        }

        return files;
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
