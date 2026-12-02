package com.blib.mod.common.network.packet;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

import com.blib.api.common.block.v1.facade.FacadeCover;
import com.blib.mod.BLib;

/**
 * Dec 1 - server to client: the facade covers on other mods' pipes ({@code ExternalFacadeCovers}). Sent for a whole
 * chunk right after the chunk itself, and for one position whenever a cover goes on, changes or comes off. Only the
 * look travels (block-state ids, which the server and client share); the items a cover gives back stay on the server.
 */
public record S2CExternalFacadeCoversPayload(List<Entry> entries) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("external_facade_covers");

    public static final Type<S2CExternalFacadeCoversPayload> TYPE = new Type<>(PAYLOAD_ID);

    /** {@code facade} -1 means the cover came off; {@code disguise} -1 means a bare frame. */
    public record Entry(
        long pos,
        int facade,
        int disguise
    ) {

        public static final StreamCodec<Entry> CODEC = RecordStreamCodec.of(
            StreamCodecs.LONG,
            Entry::pos,
            StreamCodecs.VAR_INT,
            Entry::facade,
            StreamCodecs.VAR_INT,
            Entry::disguise,
            Entry::new
        );

        /** The cover this entry describes, or null when it says the cover came off. */
        public @Nullable FacadeCover toCover() {
            if (facade < 0) {
                return null;
            }

            var facadeState = Block.BLOCK_STATE_REGISTRY.byId(facade);

            // Never trust an id to be a facade (a mismatched block list between server and client would otherwise
            // hand the renderer something that is not one).
            if (facadeState == null || !(facadeState.getBlock() instanceof com.blib.api.common.block.v1.facade.FacadeBlock)) {
                return null;
            }

            var disguiseState = disguise < 0 ? null : Block.BLOCK_STATE_REGISTRY.byId(disguise);
            var cover = new FacadeCover();
            cover.set(facadeState, ItemStack.EMPTY, disguiseState, ItemStack.EMPTY);
            return cover;
        }
    }

    public static final StreamCodec<S2CExternalFacadeCoversPayload> CODEC = RecordStreamCodec.of(
        Entry.CODEC.asList(),
        S2CExternalFacadeCoversPayload::entries,
        S2CExternalFacadeCoversPayload::new
    );

    public static Entry entry(long pos, @Nullable FacadeCover cover) {
        if (cover == null || cover.getFacade() == null) {
            return new Entry(pos, -1, -1);
        }

        var disguise = cover.getDisguise();

        return new Entry(
            pos,
            Block.BLOCK_STATE_REGISTRY.getId(cover.getFacade()),
            disguise == null ? -1 : Block.BLOCK_STATE_REGISTRY.getId(disguise)
        );
    }

    public static S2CExternalFacadeCoversPayload single(long pos, @Nullable FacadeCover cover) {
        return new S2CExternalFacadeCoversPayload(List.of(entry(pos, cover)));
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
