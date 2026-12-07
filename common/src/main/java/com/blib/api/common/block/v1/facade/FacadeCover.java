package com.blib.api.common.block.v1.facade;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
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
import net.minecraft.world.level.block.Mirror;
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
        forgetShapes();
    }

    /** Our own pipes change their cover in place (turned, replaced), so the cached shapes go with it. */
    private void forgetShapes() {
        cachedCoverShape = null;
        lastUnion = null;
        lastHide = null;
    }

    /**
     * Dec 6 - the same cover with its stair facade bent another way ({@link FacadeStairs}). Only for a cover held by a
     * block entity; a cover on another mod's pipe is replaced instead (ExternalFacadeCovers.reshape).
     */
    void reshape(BlockState bent) {
        if (facade != null && bent.getBlock() == facade.getBlock()) {
            facade = bent;
            forgetShapes();
        }
    }

    /**
     * Turns the cover with its block (a ship landing rotated). Dec 7 - the look turns too, so a monitor bank or a
     * console on the cover keeps facing the same way relative to the pipe.
     */
    public void rotate(Rotation rotation) {
        if (facade != null) {
            facade = facade.rotate(rotation);

            if (disguise != null) {
                disguise = disguise.rotate(rotation);
            }

            forgetShapes();
        }
    }

    /**
     * Dec 7 - the saved data of a block a structure is placing, with its cover's facade and look mirrored and turned
     * the same way the structure is (see {@link FacadeBlockEntity#turnSaved}). Returns the tag itself when nothing
     * changes, otherwise a changed copy.
     */
    public static CompoundTag turnSaved(CompoundTag tag, Mirror mirror, Rotation rotation) {
        if (
            (mirror == Mirror.NONE && rotation == Rotation.NONE)
                || !tag.contains(TAG, Tag.TAG_COMPOUND)
        ) {
            return tag;
        }

        var cover = tag.getCompound(TAG);
        CompoundTag changed = null;

        for (var key : new String[] { FACADE_KEY, DISGUISE_KEY }) {
            if (!cover.contains(key, Tag.TAG_COMPOUND)) {
                continue;
            }

            var turned = FacadeBlockEntity.turnStateTag(cover.getCompound(key), mirror, rotation);

            if (turned != null) {
                if (changed == null) {
                    changed = cover.copy();
                }

                changed.put(key, turned);
            }
        }

        if (changed == null) {
            return tag;
        }

        var copy = tag.copy();
        copy.put(TAG, changed);
        return copy;
    }

    public void clear() {
        facade = null;
        disguise = null;
        forgetShapes();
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
        load(tag, registries);

        var level = owner.getLevel();

        if (
            level != null
                && level.isClientSide
                && (!Objects.equals(previousFacade, facade) || !Objects.equals(previousDisguise, disguise))
        ) {
            level.sendBlockUpdated(owner.getBlockPos(), owner.getBlockState(), owner.getBlockState(), Block.UPDATE_IMMEDIATE);
        }
    }

    /**
     * Reads the cover back with no block entity behind it (a cover on another mod's pipe, see ExternalFacadeCovers).
     */
    public void load(CompoundTag tag, HolderLookup.Provider registries) {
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
    }

    /** The facade item given back when the cover comes off (empty when it went on in creative). */
    ItemStack facadeItem() {
        return facadeItem;
    }

    /** The disguise item given back when the disguise comes off (empty when it went on in creative). */
    ItemStack disguiseItem() {
        return disguiseItem;
    }

    // ---- caches for covers on other mods' pipes, which ask for their shape on every collision and render check.
    // A cover is never changed once it is in ExternalFacadeCovers (a change puts a new one), so these never go stale.

    // Each cache is ONE object written in one go, so a render thread and the server thread can never pair one pipe
    // shape with another's answer.

    private volatile @Nullable VoxelShape cachedCoverShape;

    private record UnionCache(
        VoxelShape base,
        VoxelShape union
    ) {}

    private record HideCache(
        VoxelShape base,
        boolean hide
    ) {}

    private volatile @Nullable UnionCache lastUnion;

    private volatile @Nullable HideCache lastHide;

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

    /**
     * Dec 1 - the cover state at a position, for our own pipes (their COVER property) AND other mods' pipes (whose
     * cover is kept by {@link ExternalFacadeCovers}, since their blocks have no COVER property).
     */
    public static State state(@Nullable BlockGetter level, BlockPos pos, BlockState state) {
        if (state.hasProperty(COVER)) {
            return state.getValue(COVER);
        }

        if (!ExternalFacadeCovers.isCoverable(state.getBlock())) {
            return State.NONE;
        }

        var cover = ExternalFacadeCovers.get(level, pos);

        return cover == null ? State.NONE : cover.disguise == null ? State.FRAME : State.DISGUISED;
    }

    public static @Nullable FacadeCover of(@Nullable BlockGetter level, BlockPos pos) {
        if (level != null && level.getBlockEntity(pos) instanceof FacadeCoverHolder holder) {
            return holder.getFacadeCover();
        }

        // Dec 1 - a piston-moved pipe being drawn in flight carries its cover with it.
        var moving = ExternalFacadeCovers.drawingMoved();

        if (moving != null) {
            return moving;
        }

        // Dec 1 - a cover on another mod's pipe or cable. Only where such a pipe stands, so a cover left behind by a
        // vanished pipe can never be mistaken for another block's.
        if (level == null || !ExternalFacadeCovers.isCoverable(level.getBlockState(pos).getBlock())) {
            return null;
        }

        return ExternalFacadeCovers.get(level, pos);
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

        if (cover == null || cover.facade == null || !(cover.facade.getBlock() instanceof FacadeBlock)) {
            return Shapes.block();
        }

        return cover.shape();
    }

    /** This cover's collision shape, worked out once per cover. */
    VoxelShape shape() {
        var cached = cachedCoverShape;

        if (cached != null) {
            return cached;
        }

        if (facade == null || !(facade.getBlock() instanceof FacadeBlock block)) {
            return Shapes.empty();
        }

        cached = FacadeGeometry.collision(block.geometryShape(facade), block.geometryFacing(facade), facade.getValue(FacadeBlock.HALF));
        cachedCoverShape = cached;
        return cached;
    }

    /**
     * Another mod's pipe shape with this cover added - the last answer is kept, since a pipe's shape rarely changes.
     */
    VoxelShape unionWith(VoxelShape base) {
        var cache = lastUnion;

        if (cache != null && (cache.base() == base || cache.union() == base)) {
            // The second case: vanilla's two-argument getCollisionShape hands on to the three-argument one when a
            // state has no cache, so the cover can be asked to add itself to a shape that already has it.
            return cache.union();
        }

        var union = Shapes.or(base, shape());
        lastUnion = new UnionCache(base, union);
        return union;
    }

    /**
     * [stated] Dec 1: another mod's pipe hidden inside a DISGUISED cover is not drawn, but a large pipe that pokes out
     * past the cover's shape still shows - unless it pokes out by a pixel or less, which is hidden like a full block
     * would hide it. A bare frame is see-through, so the pipe always shows through it.
     */
    boolean hides(VoxelShape pipe) {
        if (disguise == null) {
            return false;
        }

        var cache = lastHide;

        if (cache != null && cache.base() == pipe) {
            return cache.hide();
        }

        var grown = Shapes.empty();

        for (var box : shape().toAabbs()) {
            grown = Shapes.joinUnoptimized(grown, Shapes.create(box.inflate(1.0 / 16.0)), net.minecraft.world.phys.shapes.BooleanOp.OR);
        }

        var hide = !Shapes.joinIsNotEmpty(pipe, grown.optimize(), net.minecraft.world.phys.shapes.BooleanOp.ONLY_FIRST);
        lastHide = new HideCache(pipe, hide);
        return hide;
    }

    /**
     * A disguised cover blocks light like a real wall; a bare frame lets it through. ⚠ This form knows only the block
     * state, so it says "wall" for a disguised cover of ANY shape - which is what a pipe's own {@code getLightBlock}
     * and {@code propagatesSkylightDown} should go on saying: the game works those out ONCE per block state and keeps
     * the answer, so they cannot know the cover's shape. BLib steps in ahead of that kept answer for a disguised cover
     * that is not a wall (MixinBlockStateBase_ExternalFacadeCover), using
     * {@link #blocksLight(BlockState, BlockGetter, BlockPos)}.
     */
    public static boolean blocksLight(BlockState state) {
        return state(state) == State.DISGUISED;
    }

    /**
     * Dec 6 - [stated] a stair facade disguised as grey industrial concrete over a pipe "looks different from the
     * normal one ... its colored oddly". Every disguised cover made its whole space a solid wall to light, whatever its
     * shape. A real staircase lets light into the open part of its block, and its tread and riser are lit by it; the
     * cover's were lit by nothing, so they drew dark. Only a cover that really is a wall blocks light now: a full block
     * in a solid disguise ({@link #isWall}). A stair, slab or slope cover, or one disguised as glass, lets light
     * through as the bare pipe does.
     * <p>
     * ⚠ Asked on the lighting thread, which may not touch block entities: the answer is read from the per-level note
     * kept by FacadeCoverLights. Where there is no note (a place not loaded yet, or no world to ask) a disguised cover
     * is still taken for a wall, as before.
     * </p>
     */
    public static boolean blocksLight(BlockState state, @Nullable BlockGetter level, BlockPos pos) {
        if (state(state) != State.DISGUISED) {
            return false;
        }

        return com.blib.internal.facade.FacadeCoverLights.isWall(ExternalFacadeCovers.levelOf(level), pos.asLong());
    }

    /** {@return whether this cover shuts light out like a wall} A full block, in a disguise that is not see-through. */
    public boolean isWall() {
        return facade != null
            && disguise != null
            && facade.getBlock() instanceof FacadeBlock block
            && block.geometryShape(facade) == FacadeShape.BLOCK
            && disguise.isSolidRender(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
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

                    // Dec 6 - a stair cover bends to the stairs around it, and they to it.
                    if (FacadeStairs.isStairs(facadeState)) {
                        FacadeStairs.refreshWithNeighbours(level, pos);
                    }
                }

                playPlace(level, pos, facadeState, player);
            }

            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        // Dec 6 - stairs and slabs give the look of the block they are made from (FacadeBlock.disguiseOf).
        var held = FacadeBlock.disguiseOf(blockItem.getBlock(), stack, player, hand, hit);

        if (current == State.FRAME && FacadeBlock.canDisguiseCoverAs(held)) {
            if (!level.isClientSide) {
                var cover = of(level, pos);

                if (cover != null && cover.facade != null) {
                    var disguiseState = held;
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
        if (current == State.DISGUISED && FacadeBlock.canDisguiseCoverAs(held)) {
            var cover = of(level, pos);
            var disguiseState = held;

            if (cover == null || cover.facade == null || FacadeBlock.sameLook(cover.disguise, disguiseState)) {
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
        // Dec 1 - another mod's pipe or cable keeps its cover in ExternalFacadeCovers.
        if (!state.hasProperty(COVER) && ExternalFacadeCovers.isCoverable(state.getBlock())) {
            return ExternalFacadeCovers.tryBreak(level, pos, player);
        }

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

        // Dec 6 - a stair cover gone: the stairs beside it straighten.
        if (FacadeStairs.isStairs(facadeState)) {
            FacadeStairs.refreshAround(level, pos);
        }

        return true;
    }

    /** The covered block itself is gone (exploded, replaced): drop the facade and its disguise block. */
    public static void dropContents(Level level, BlockPos pos, BlockState state, BlockState newState) {
        if (state.is(newState.getBlock())) {
            return;
        }

        var cover = of(level, pos);

        if (cover != null) {
            var wasStairs = FacadeStairs.isStairs(cover.facade);
            dropItems(level, pos, cover);
            cover.clear();

            // Dec 6 - the stairs beside it straighten.
            if (wasStairs) {
                FacadeStairs.refreshAround(level, pos);
            }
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

    static void markUpdated(Level level, BlockPos pos) {
        var entity = level.getBlockEntity(pos);

        if (entity != null) {
            entity.setChanged();
            level.sendBlockUpdated(pos, entity.getBlockState(), entity.getBlockState(), Block.UPDATE_CLIENTS);

            // Dec 6 - a cover disguised as a light block gives off its light (FacadeCoverLights).
            if (entity instanceof FacadeCoverHolder holder) {
                com.blib.internal.facade.FacadeCoverLights.changed(level, pos, entity, holder.getFacadeCover());
            }
        }
    }

    static void playPlace(Level level, BlockPos pos, BlockState placed, @Nullable Player player) {
        var sound = placed.getSoundType();
        level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS, (sound.getVolume() + 1.0f) / 2.0f, sound.getPitch() * 0.8f);
        level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
    }

    static void playBreak(Level level, BlockPos pos, @Nullable BlockState removed, @Nullable Player player) {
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
