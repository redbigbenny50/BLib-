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

    /** Dec 7 - the facade's facing the look was last put right for. */
    private static final String DISGUISE_FACING_KEY = "DisguiseFacing";

    private static final String RETURN_ITEM_KEY = "DisguiseItem";

    private @Nullable BlockState disguise;

    private ItemStack returnItem = ItemStack.EMPTY;

    /**
     * Dec 7 - the facade's facing that the look was last put right for. Saved with the look, so whatever turns a facade
     * - a structure, a ship landing, WorldEdit, Create, another mod moving blocks - the look turns with it the next
     * time this block entity sees its state, by the same quarter-turns. [stated] "world edit rotating structure placing
     * other mods moving them etc".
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
     * Dec 7 - the facade's state changed in place (a mod turning it, a wrench). Server only: a client gets the look the
     * server worked out in the block-update packet, so turning it here as well would turn it twice.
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
     * [stated] "each of these tanks and tubes should have a monitor and screen facing under it but its like it rotated
     * the wrong way": turns the look by however many quarter-turns the facade turned since the look was last put right.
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
     * Dec 7 - the saved data of a facade a structure is placing, with its look mirrored and turned the same way the
     * structure is. Vanilla turns the facade's block state as it places it but loads the saved data as it is, so a look
     * with a facing (a monitor bank, a console) faced the way it was saved. Returns the tag itself when nothing
     * changes, otherwise a changed copy, so the template's own data is never touched.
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

        // The look turns with the facade if the facade was turned since it was saved; a save from before this has no
        // facing, so the look is taken as right for the facing the facade has now.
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
