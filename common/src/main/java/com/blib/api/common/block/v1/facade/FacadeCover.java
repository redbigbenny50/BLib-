package com.blib.api.common.block.v1.facade;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * ⭐ A FACADE COVER ON A PIPE OR CABLE. [stated] Nov 3: "Any shape can hold a pipe or cable ... hidden wherever the
 * shape covers it, and left in place when the facade is broken." Pipe networks find each other BY BLOCK, so the pipe
 * stays the block in that space and carries the facade as a cover.
 * <p>
 * <b>Wiring a block in</b> ({@link FacadeCoverable}): declare {@link #COVER} in its state definition, create a block
 * entity implementing {@link FacadeCoverHolder} whenever {@code COVER} is not {@code NONE}, and route these calls:
 * </p>
 * <ul>
 * <li>{@code useItemOn}: {@link #tryUseItem} first (adds a cover, or disguises one).</li>
 * <li>{@code useWithoutItem}: {@link #tryUndisguise} first (sneak + empty hands takes the disguise back).</li>
 * <li>{@code getShape} / {@code getCollisionShape}: union with {@link #coverShape}.</li>
 * <li>{@code getLightBlock} / {@code propagatesSkylightDown}: {@link #blocksLight}.</li>
 * <li>{@code onRemove} (block gone): {@link #dropContents}.</li>
 * <li>Block entity save, load and update tag: {@link #save}, {@link #load}, {@link #writeClient}.</li>
 * </ul>
 * Breaking a covered block takes off the cover first and leaves the block (BLib's break hook on each loader, after
 * claim and game-mode checks). Rendering is BLib's too: covered block states get a model that adds the cover.
 */
public final class FacadeCover {

    /**
     * [stated] Nov 4: a disguised cover blocks light like a real wall, so the state knows all three. Lighting and mob
     * pathfinding only ever see the block state, never the block entity.
     */
    public enum State implements StringRepresentable {

        NONE("none"),
        FRAME("frame"),
        DISGUISED("disguised");

        private final String name;

        State(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    public static final EnumProperty<State> COVER = EnumProperty.create("cover", State.class);

    private static final String TAG = "FacadeCover";

    private static final String FACADE_KEY = "Facade";

    private static final String DISGUISE_KEY = "Disguise";

    private static final String FACADE_ITEM_KEY = "FacadeItem";

    private static final String DISGUISE_ITEM_KEY = "DisguiseItem";

    /** The facade block state (its FACING and HALF give the cover's pose), or null when uncovered. */
    private @Nullable BlockState facade;

    private @Nullable BlockState disguise;

    /** Given back when the cover comes off; empty when it was added in creative. */
    private ItemStack facadeItem = ItemStack.EMPTY;

    private ItemStack disguiseItem = ItemStack.EMPTY;

    public @Nullable BlockState getFacade() {
        return facade;
    }

    public @Nullable BlockState getDisguise() {
        return disguise;
    }

    public boolean isPresent() {
        return facade != null;
    }

    public void set(BlockState facadeState, ItemStack facadeItem, @Nullable BlockState disguise, ItemStack disguiseItem) {
        this.facade = facadeState.hasProperty(FacadeBlock.DISGUISED) ? facadeState.setValue(FacadeBlock.DISGUISED, false) : facadeState;
        this.facadeItem = facadeItem.copy();
        this.disguise = disguise;
        this.disguiseItem = disguiseItem.copy();
    }

    /** Turns the cover with its block (a ship landing rotated, a structure placed rotated). */
    public void rotate(Rotation rotation) {
        if (facade != null) {
            facade = facade.rotate(rotation);
        }
    }

    public void clear() {
        facade = null;
        disguise = null;
        facadeItem = ItemStack.EMPTY;
        disguiseItem = ItemStack.EMPTY;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Saving and syncing
    // -----------------------------------------------------------------------------------------------------------------

    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        if (facade == null) {
            return;
        }

        var cover = writeLook();

        if (!facadeItem.isEmpty()) {
            cover.put(FACADE_ITEM_KEY, facadeItem.save(registries));
        }

        if (!disguiseItem.isEmpty()) {
            cover.put(DISGUISE_ITEM_KEY, disguiseItem.save(registries));
        }

        tag.put(TAG, cover);
    }

    /** Only the look goes to clients; the stored items are server business. */
    public void writeClient(CompoundTag tag) {
        if (facade != null) {
            tag.put(TAG, writeLook());
        }
    }

    /**
     * Reads the cover back. On a client, re-meshes the section when the look changed (the look arrives in the block
     * entity's update packet, which can land after the block-state change that re-meshed it last).
     */
    public void load(CompoundTag tag, HolderLookup.Provider registries, BlockEntity owner) {
        var previousFacade = facade;
        var previousDisguise = disguise;
        clear();

        if (tag.contains(TAG)) {
            var cover = tag.getCompound(TAG);
            var blocks = registries.lookupOrThrow(Registries.BLOCK);
            var readFacade = NbtUtils.readBlockState(blocks, cover.getCompound(FACADE_KEY));
            facade = readFacade.getBlock() instanceof FacadeBlock ? readFacade : null;

            if (facade != null && cover.contains(DISGUISE_KEY)) {
                var readDisguise = NbtUtils.readBlockState(blocks, cover.getCompound(DISGUISE_KEY));
                disguise = readDisguise.isAir() ? null : readDisguise;
            }

            facadeItem = cover.contains(FACADE_ITEM_KEY)
                ? ItemStack.parse(registries, cover.get(FACADE_ITEM_KEY)).orElse(ItemStack.EMPTY)
                : ItemStack.EMPTY;
            disguiseItem = cover.contains(DISGUISE_ITEM_KEY)
                ? ItemStack.parse(registries, cover.get(DISGUISE_ITEM_KEY)).orElse(ItemStack.EMPTY)
                : ItemStack.EMPTY;
        }

        var level = owner.getLevel();

        if (
            level != null
                && level.isClientSide
                && (!Objects.equals(previousFacade, facade) || !Objects.equals(previousDisguise, disguise))
        ) {
            level.sendBlockUpdated(owner.getBlockPos(), owner.getBlockState(), owner.getBlockState(), Block.UPDATE_IMMEDIATE);
        }
    }

    private CompoundTag writeLook() {
        var cover = new CompoundTag();
        cover.put(FACADE_KEY, NbtUtils.writeBlockState(Objects.requireNonNull(facade)));

        if (disguise != null) {
            cover.put(DISGUISE_KEY, NbtUtils.writeBlockState(disguise));
        }

        return cover;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Block rules
    // -----------------------------------------------------------------------------------------------------------------

    public static State state(BlockState state) {
        return state.hasProperty(COVER) ? state.getValue(COVER) : State.NONE;
    }

    public static @Nullable FacadeCover of(@Nullable BlockGetter level, BlockPos pos) {
        return level != null && level.getBlockEntity(pos) instanceof FacadeCoverHolder holder ? holder.getFacadeCover() : null;
    }

    /**
     * The cover's collision for a covered block. With no world to look in (vanilla works out each state's "solid" flag
     * once, against an empty world) a covered state answers a full block, so mob pathfinding treats every covered pipe
     * as floor, like any facade (every shape counts as solid, the Nov 5 vertical pieces included).
     */
    public static VoxelShape coverShape(BlockState state, @Nullable BlockGetter level, BlockPos pos) {
        if (state(state) == State.NONE) {
            return Shapes.empty();
        }

        var cover = of(level, pos);

        if (cover == null || cover.facade == null || !(cover.facade.getBlock() instanceof FacadeBlock block)) {
            return Shapes.block();
        }

        return FacadeGeometry.collision(
            block.geometryShape(cover.facade),
            cover.facade.getValue(FacadeBlock.FACING),
            cover.facade.getValue(FacadeBlock.HALF)
        );
    }

    /** A disguised cover blocks light like a real wall; a bare frame lets it through. */
    public static boolean blocksLight(BlockState state) {
        return state(state) == State.DISGUISED;
    }

    /**
     * Right-click with an item: a facade adds a cover in that shape (placed by the facade's own rules from where you
     * click); a solid full block disguises an existing cover. Anything else passes on to the block's own handling.
     */
    public static ItemInteractionResult tryUseItem(
        ItemStack stack,
        BlockState state,
        Level level,
        BlockPos pos,
        Player player,
        InteractionHand hand,
        BlockHitResult hit
    ) {
        if (!(stack.getItem() instanceof BlockItem blockItem) || !state.hasProperty(COVER)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        var current = state.getValue(COVER);
        var creative = player.getAbilities().instabuild;

        if (blockItem.getBlock() instanceof FacadeBlock facadeBlock && current == State.NONE) {
            if (!level.isClientSide) {
                var facadeState = facadeBlock.placementState(level, player.getDirection(), hit.getDirection(), pos, hit.getLocation());
                level.setBlock(pos, state.setValue(COVER, State.FRAME), Block.UPDATE_ALL);
                var cover = of(level, pos);

                if (cover != null) {
                    cover.set(facadeState, creative ? ItemStack.EMPTY : stack.copyWithCount(1), null, ItemStack.EMPTY);
                    markUpdated(level, pos);

                    if (!creative) {
                        stack.shrink(1);
                    }
                }

                playPlace(level, pos, facadeState, player);
            }

            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        if (current == State.FRAME && FacadeBlock.canDisguiseCoverAs(blockItem.getBlock().defaultBlockState())) {
            if (!level.isClientSide) {
                var cover = of(level, pos);

                if (cover != null && cover.facade != null) {
                    var disguiseState = blockItem.getBlock().defaultBlockState();
                    level.setBlock(pos, state.setValue(COVER, State.DISGUISED), Block.UPDATE_ALL);
                    cover.disguise = disguiseState;
                    cover.disguiseItem = creative ? ItemStack.EMPTY : stack.copyWithCount(1);
                    markUpdated(level, pos);

                    if (!creative) {
                        stack.shrink(1);
                    }

                    playPlace(level, pos, disguiseState, player);
                }
            }

            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        // Nov 5 - [stated] a disguised cover takes a DIFFERENT block as its new disguise and hands the old one back,
        // like a
        // facade block. The same block passes through (build against it as usual).
        if (current == State.DISGUISED && FacadeBlock.canDisguiseCoverAs(blockItem.getBlock().defaultBlockState())) {
            var cover = of(level, pos);
            var disguiseState = blockItem.getBlock().defaultBlockState();

            if (cover == null || cover.facade == null || cover.disguise == disguiseState) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }

            if (!level.isClientSide) {
                var old = cover.disguiseItem.copy();
                cover.disguise = disguiseState;
                cover.disguiseItem = creative ? ItemStack.EMPTY : stack.copyWithCount(1);
                markUpdated(level, pos);

                if (!creative) {
                    stack.shrink(1);
                }

                if (!old.isEmpty()) {
                    player.getInventory().placeItemBackInInventory(old);
                }

                playPlace(level, pos, disguiseState, player);
            }

            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    /** Sneak + right-click with both hands empty on a disguised cover gives the disguise block back. */
    public static InteractionResult tryUndisguise(BlockState state, Level level, BlockPos pos, Player player) {
        if (!player.isSecondaryUseActive() || state(state) != State.DISGUISED) {
            return InteractionResult.PASS;
        }

        if (!level.isClientSide) {
            var cover = of(level, pos);
            var item = ItemStack.EMPTY;

            if (cover != null) {
                item = cover.disguiseItem;
                cover.disguise = null;
                cover.disguiseItem = ItemStack.EMPTY;
            }

            level.setBlock(pos, state.setValue(COVER, State.FRAME), Block.UPDATE_ALL);
            markUpdated(level, pos);

            if (!item.isEmpty()) {
                player.getInventory().placeItemBackInInventory(item);
            }

            playBreak(level, pos, cover != null ? cover.facade : null, player);
        }

        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /**
     * Breaking a covered block takes the cover off instead and leaves the block. Called by BLib's break hook on each
     * loader, after claim protection and game-mode checks. Returns true when the break was used up removing a cover.
     */
    public static boolean tryBreakCover(Level level, BlockPos pos, BlockState state, @Nullable Player player) {
        if (state(state) == State.NONE || level.isClientSide) {
            return false;
        }

        var cover = of(level, pos);
        var facadeState = cover != null ? cover.facade : null;

        if (cover != null) {
            dropItems(level, pos, cover);
            cover.clear();
        }

        level.setBlock(pos, state.setValue(COVER, State.NONE), Block.UPDATE_ALL);
        markUpdated(level, pos);
        playBreak(level, pos, facadeState, player);

        return true;
    }

    /** The covered block itself is gone (exploded, replaced): drop the facade and its disguise block. */
    public static void dropContents(Level level, BlockPos pos, BlockState state, BlockState newState) {
        if (state.is(newState.getBlock())) {
            return;
        }

        var cover = of(level, pos);

        if (cover != null) {
            dropItems(level, pos, cover);
            cover.clear();
        }
    }

    private static void dropItems(Level level, BlockPos pos, FacadeCover cover) {
        if (!cover.facadeItem.isEmpty()) {
            Block.popResource(level, pos, cover.facadeItem.copy());
        }

        if (!cover.disguiseItem.isEmpty()) {
            Block.popResource(level, pos, cover.disguiseItem.copy());
        }
    }

    private static void markUpdated(Level level, BlockPos pos) {
        var entity = level.getBlockEntity(pos);

        if (entity != null) {
            entity.setChanged();
            level.sendBlockUpdated(pos, entity.getBlockState(), entity.getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void playPlace(Level level, BlockPos pos, BlockState placed, @Nullable Player player) {
        var sound = placed.getSoundType();
        level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS, (sound.getVolume() + 1.0f) / 2.0f, sound.getPitch() * 0.8f);
        level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
    }

    private static void playBreak(Level level, BlockPos pos, @Nullable BlockState removed, @Nullable Player player) {
        if (removed != null) {
            var sound = removed.getSoundType();
            level.playSound(
                null,
                pos,
                sound.getBreakSound(),
                SoundSource.BLOCKS,
                (sound.getVolume() + 1.0f) / 2.0f,
                sound.getPitch() * 0.8f
            );
        }

        level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
    }
}
