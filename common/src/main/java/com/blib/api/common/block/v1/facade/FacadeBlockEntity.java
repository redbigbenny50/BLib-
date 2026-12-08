package com.blib.api.common.block.v1.facade;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * What a disguised facade looks like, plus the one block used up to disguise it (returned on removal; none in
 * creative). Only exists while {@code DISGUISED} is true, so undisguised frames cost no more than plain blocks. The
 * look syncs in the block-update packet.
 */
public class FacadeBlockEntity extends BlockEntity {

    private static final String DISGUISE_KEY = "Disguise";

    /** Save key for {@code disguiseFacing}. */
    private static final String DISGUISE_FACING_KEY = "DisguiseFacing";

    private static final String RETURN_ITEM_KEY = "DisguiseItem";

    private @Nullable BlockState disguise;

    private ItemStack returnItem = ItemStack.EMPTY;

    /**
     * The facade's facing that the look was last oriented for. Saved with the look, so whatever turns a facade (a
     * structure, WorldEdit, Create, another mod moving blocks) the look turns with it by the same quarter-turns the
     * next time this block entity sees its state.
     */
    private @Nullable Direction disguiseFacing;

    public FacadeBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public @Nullable BlockState getDisguise() {
        return disguise;
    }

    public ItemStack getReturnItem() {
        return returnItem;
    }

    public void setDisguise(BlockState disguise, ItemStack returnItem) {
        this.disguise = disguise;
        this.returnItem = returnItem.copy();
        this.disguiseFacing = facingOf(getBlockState());
        markUpdated();
    }

    /**
     * The facade's state changed in place (a mod turning it, a wrench). Server only: a client gets the look the server
     * worked out in the block-update packet, so turning it here as well would turn it twice.
     */
    @Override
    public void setBlockState(BlockState state) {
        super.setBlockState(state);

        if (level == null || !level.isClientSide) {
            var before = disguise;
            followFacing(state);

            if (before != disguise) {
                markUpdated();
            }
        }
    }

    private static @Nullable Direction facingOf(BlockState state) {
        return state.hasProperty(FacadeBlock.FACING) ? state.getValue(FacadeBlock.FACING) : null;
    }

    /**
     * Turns the look by however many quarter-turns the facade turned since the look was last oriented, so a disguise
     * with a front keeps facing the right way.
     */
    private void followFacing(BlockState state) {
        var now = facingOf(state);

        if (now == null) {
            return;
        }

        if (disguise != null && disguiseFacing != null && disguiseFacing != now) {
            for (var rotation : Rotation.values()) {
                if (rotation.rotate(disguiseFacing) == now) {
                    disguise = disguise.rotate(rotation);
                    break;
                }
            }
        }

        disguiseFacing = now;
    }

    /**
     * The saved data of a facade a structure is placing, with its look mirrored and turned the same way as the
     * structure. Vanilla turns the facade's block state as it places it but loads the saved data unchanged, so a look
     * with a facing would keep its saved direction. Returns the tag itself when nothing changes, otherwise a changed
     * copy, so the template's own data is never touched.
     */
    public static CompoundTag turnSaved(CompoundTag tag, Mirror mirror, Rotation rotation) {
        // A look saved with its facade's facing turns itself as it loads (followFacing); only older saves need this.
        if (
            (mirror == Mirror.NONE && rotation == Rotation.NONE)
                || !tag.contains(DISGUISE_KEY, Tag.TAG_COMPOUND)
                || tag.contains(DISGUISE_FACING_KEY, Tag.TAG_STRING)
        ) {
            return tag;
        }

        var turned = turnStateTag(tag.getCompound(DISGUISE_KEY), mirror, rotation);

        if (turned == null) {
            return tag;
        }

        var copy = tag.copy();
        copy.put(DISGUISE_KEY, turned);
        return copy;
    }

    /**
     * A saved block state mirrored then turned, the order vanilla uses for structure blocks. Null when it does not
     * change, or when its block is not known (a removed mod): that is left exactly as saved.
     */
    static @Nullable CompoundTag turnStateTag(CompoundTag stateTag, Mirror mirror, Rotation rotation) {
        var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), stateTag);

        if (state.isAir()) {
            return null;
        }

        var turned = state.mirror(mirror).rotate(rotation);
        return turned == state ? null : NbtUtils.writeBlockState(turned);
    }

    /** Clears the disguise and hands back the stored block item (empty if nothing was used up). */
    public ItemStack clearDisguise() {
        var item = returnItem;
        disguise = null;
        returnItem = ItemStack.EMPTY;
        markUpdated();
        return item;
    }

    private void markUpdated() {
        setChanged();

        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);

        if (disguise != null) {
            tag.put(DISGUISE_KEY, NbtUtils.writeBlockState(disguise));

            if (disguiseFacing != null) {
                tag.putString(DISGUISE_FACING_KEY, disguiseFacing.getName());
            }
        }

        if (!returnItem.isEmpty()) {
            tag.put(RETURN_ITEM_KEY, returnItem.save(registries));
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        var previous = disguise;

        if (tag.contains(DISGUISE_KEY)) {
            var read = NbtUtils.readBlockState(registries.lookupOrThrow(Registries.BLOCK), tag.getCompound(DISGUISE_KEY));
            // A block from a removed mod reads back as air: show the plain frame rather than an invisible block.
            disguise = read.isAir() ? null : read;
        } else {
            disguise = null;
        }

        // The look turns with the facade if the facade was turned since it was saved; an older save with no facing
        // takes the look as right for the facade's current facing.
        var savedFacing = tag.contains(DISGUISE_FACING_KEY, Tag.TAG_STRING)
            ? Direction.byName(tag.getString(DISGUISE_FACING_KEY))
            : null;

        if (savedFacing != null && savedFacing.getAxis().isHorizontal()) {
            disguiseFacing = savedFacing;
            followFacing(getBlockState());
        } else {
            disguiseFacing = facingOf(getBlockState());
        }

        returnItem = tag.contains(RETURN_ITEM_KEY)
            ? ItemStack.parse(registries, tag.get(RETURN_ITEM_KEY)).orElse(ItemStack.EMPTY)
            : ItemStack.EMPTY;

        // Client: the look arrived in a block-update packet. Re-mesh this section so it shows (UPDATE_IMMEDIATE).
        if (level != null && level.isClientSide && !Objects.equals(previous, disguise)) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_IMMEDIATE);
        }
    }

    /** Only the look goes to clients; the stored item is server business. */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();

        if (disguise != null) {
            tag.put(DISGUISE_KEY, NbtUtils.writeBlockState(disguise));
        }

        return tag;
    }

    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
