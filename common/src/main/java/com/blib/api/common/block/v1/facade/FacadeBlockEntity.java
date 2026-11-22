package com.blib.api.common.block.v1.facade;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * ⭐ WHAT A DISGUISED FACADE IS DISGUISED AS. [stated] Nov 3: "right-click with a solid full block to copy its look,
 * stored inside. Sneak + right-click with an empty hand takes it back out."
 * <p>
 * Only disguised facades have one: {@link FacadeBlock#newBlockEntity} returns null while {@code DISGUISED} is false,
 * and vanilla's {@code LevelChunk.setBlockState} creates the block entity the moment the state flips to disguised
 * (verified in the 1.21.1 bytecode). Big undisguised frames therefore cost no more than plain blocks.
 * </p>
 * <p>
 * Holds the look ({@link #getDisguise()}) and the one block item that was used up ({@link #getReturnItem()}): given
 * back on removal, dropped if the facade is broken. In creative nothing is used up, so nothing is stored to give back.
 * The look is sent to clients in the block-update packet; the client re-meshes its section when it changes.
 * </p>
 */
public class FacadeBlockEntity extends BlockEntity {

    private static final String DISGUISE_KEY = "Disguise";

    private static final String RETURN_ITEM_KEY = "DisguiseItem";

    private @Nullable BlockState disguise;

    private ItemStack returnItem = ItemStack.EMPTY;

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
        markUpdated();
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

        returnItem = tag.contains(RETURN_ITEM_KEY)
            ? ItemStack.parse(registries, tag.get(RETURN_ITEM_KEY)).orElse(ItemStack.EMPTY)
            : ItemStack.EMPTY;

        // Client: the look arrived in a block-update packet. Re-mesh this section so it shows (flag 8 = rerender only).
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
