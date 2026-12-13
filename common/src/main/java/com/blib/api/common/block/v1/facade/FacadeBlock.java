package com.blib.api.common.block.v1.facade;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * A facade frame block in one of the {@link FacadeShape}s; mods register one block per shape plus one
 * {@link FacadeBlockEntity} type. Placement follows vanilla stairs. Right-click with a solid full block to disguise it
 * (one block stored, returned on sneak + empty-hand use or on break), or with a {@link FacadeCoverable} item to put a
 * pipe inside. {@link #DISGUISED} switches light and culling (see-through until disguised), so register it without
 * {@code noOcclusion()}, in the cutout layer.
 */
public class FacadeBlock extends Block implements EntityBlock {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    public static final EnumProperty<Half> HALF = BlockStateProperties.HALF;

    public static final BooleanProperty DISGUISED = BooleanProperty.create("disguised");

    /**
     * A slope turned sideways to fill a wall corner. Only SLOPE blocks have it. A sideways slope stands its triangle
     * upright, which is exactly the TRIANGLE shape's geometry, so it borrows that ({@link #geometryShape}) while
     * staying a Slope (same block, same drop).
     */
    public static final BooleanProperty SIDEWAYS = BooleanProperty.create("sideways");

    /**
     * How a stair facade bends to the stair facades around it, by vanilla's staircase rule ({@link FacadeStairs}). Only
     * STAIRS has it. A bent stair is drawn and collided as one of the two geometry-only shapes ({@link #geometryShape},
     * {@link #geometryFacing}) while staying a Stairs facade (same block, same drop). Older saves without the property
     * load as straight.
     */
    public static final EnumProperty<net.minecraft.world.level.block.state.properties.StairsShape> STAIRS_SHAPE =
        BlockStateProperties.STAIRS_SHAPE;

    /**
     * The light a disguised facade gives off: its disguise's own light level, 0 when bare. Values 16 and 17 are
     * {@link #CLEAR} and {@link #CLEAR_DARK}. Light is fixed per block state in vanilla (Fabric cannot ask the block
     * entity), so it lives in the state and is set by {@link #withDisguise} on every path that changes the disguise.
     */
    public static final IntegerProperty LIGHT = IntegerProperty.create("light", 0, 17);

    /**
     * {@link #LIGHT} value for a see-through (glass) disguise that lets light through. It gives off no light, hides
     * nothing behind it and darkens no corners. Kept in the light property rather than a new one so the block state
     * count grows by 2 values instead of doubling.
     */
    public static final int CLEAR = 16;

    /** {@link #LIGHT} value for a see-through disguise that stops light (tinted glass). */
    public static final int CLEAR_DARK = 17;

    /**
     * The shape being constructed, for {@link #createBlockStateDefinition}, which vanilla calls from inside the Block
     * constructor before {@link #shape} can be set. Lets only SLOPE get {@link #SIDEWAYS} and only STAIRS get
     * {@link #STAIRS_SHAPE}, so other shapes do not multiply their block states for nothing.
     */
    private static final ThreadLocal<FacadeShape> CONSTRUCTING = new ThreadLocal<>();

    private final FacadeShape shape;

    private final Supplier<? extends BlockEntityType<? extends FacadeBlockEntity>> blockEntityType;

    public FacadeBlock(
        FacadeShape shape,
        Supplier<? extends BlockEntityType<? extends FacadeBlockEntity>> blockEntityType,
        Properties properties
    ) {
        super(constructing(shape, properties.lightLevel(FacadeBlock::lightOf)));
        CONSTRUCTING.remove();
        this.shape = shape;
        this.blockEntityType = blockEntityType;
        var defaults = stateDefinition.any()
            .setValue(FACING, Direction.NORTH)
            .setValue(HALF, Half.BOTTOM)
            .setValue(DISGUISED, false)
            .setValue(LIGHT, 0);

        if (defaults.hasProperty(SIDEWAYS)) {
            defaults = defaults.setValue(SIDEWAYS, false);
        }

        if (defaults.hasProperty(STAIRS_SHAPE)) {
            defaults = defaults.setValue(STAIRS_SHAPE, net.minecraft.world.level.block.state.properties.StairsShape.STRAIGHT);
        }

        registerDefaultState(defaults);
    }

    private static int lightOf(BlockState state) {
        var light = state.hasProperty(LIGHT) ? state.getValue(LIGHT) : 0;
        return light <= 15 ? light : 0;
    }

    /** Disguised as glass: see-through, so it hides nothing behind it (CLEAR or CLEAR_DARK). */
    public static boolean isSeeThrough(BlockState state) {
        return state.getValue(DISGUISED) && state.hasProperty(LIGHT) && state.getValue(LIGHT) >= CLEAR;
    }

    /**
     * This facade state wearing {@code disguise} - DISGUISED on and the disguise's own light level - or bare when it is
     * null (DISGUISED off, no light). Every path that changes a facade's disguise sets its state through this, so the
     * look and the light can never disagree.
     */
    public static BlockState withDisguise(BlockState state, @org.jetbrains.annotations.Nullable BlockState disguise) {
        var result = state.setValue(DISGUISED, disguise != null);

        if (result.hasProperty(LIGHT)) {
            int light;

            if (disguise == null) {
                light = 0;
            } else if (!disguise.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
                // Glass: see-through. Tinted glass still stops light, as the real block does.
                light = disguise.getLightBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) > 0 ? CLEAR_DARK : CLEAR;
            } else {
                light = lightOfDisguise(disguise);
            }

            result = result.setValue(LIGHT, light);
        }

        return result;
    }

    /**
     * The light a disguise gives off, 0 to 15: its own light level, and none for a see-through one (glass) or no
     * disguise. Shared by facade blocks and covers over pipes or cables.
     */
    public static int lightOfDisguise(@org.jetbrains.annotations.Nullable BlockState disguise) {
        if (disguise == null || !disguise.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
            return 0;
        }

        return Math.max(0, Math.min(15, disguise.getLightEmission()));
    }

    private static Properties constructing(FacadeShape shape, Properties properties) {
        CONSTRUCTING.set(shape);
        return properties;
    }

    /**
     * The shape this state is drawn, collided and occluded as: its own, except a sideways SLOPE (drawn as TRIANGLE) and
     * a bent STAIRS (drawn as STAIRS_INNER or STAIRS_OUTER). Everything that turns a facade state into faces or
     * collision uses this.
     */
    public FacadeShape geometryShape(BlockState state) {
        if (state.hasProperty(STAIRS_SHAPE)) {
            return switch (state.getValue(STAIRS_SHAPE)) {
                case STRAIGHT -> shape;
                case INNER_LEFT, INNER_RIGHT -> FacadeShape.STAIRS_INNER;
                case OUTER_LEFT, OUTER_RIGHT -> FacadeShape.STAIRS_OUTER;
            };
        }

        return state.hasProperty(SIDEWAYS) && state.getValue(SIDEWAYS) ? FacadeShape.TRIANGLE : shape;
    }

    /**
     * The facing {@link #geometryShape} is posed with: the state's own, except a stair bent to the left. The bent stair
     * shapes are described with their corner on the right, and a left-hand corner is the same piece seen from the
     * facing one step counter-clockwise. Use this with {@link #geometryShape}, never FACING directly.
     */
    public Direction geometryFacing(BlockState state) {
        var facing = state.getValue(FACING);

        if (state.hasProperty(STAIRS_SHAPE)) {
            var bend = state.getValue(STAIRS_SHAPE);

            if (
                bend == net.minecraft.world.level.block.state.properties.StairsShape.INNER_LEFT
                    || bend == net.minecraft.world.level.block.state.properties.StairsShape.OUTER_LEFT
            ) {
                return facing.getCounterClockWise();
            }
        }

        return facing;
    }

    public FacadeShape getFacadeShape() {
        return shape;
    }

    /**
     * The item this facade is given back as when it comes off a pipe. Override when the block has no item of its own,
     * e.g. several block variants that share one item per shape.
     */
    public ItemStack getFacadeItem(BlockState state) {
        return new ItemStack(this);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HALF, DISGUISED, LIGHT);

        if (CONSTRUCTING.get() == FacadeShape.SLOPE) {
            builder.add(SIDEWAYS);
        }

        if (CONSTRUCTING.get() == FacadeShape.STAIRS) {
            builder.add(STAIRS_SHAPE);
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Placement and shape
    // -----------------------------------------------------------------------------------------------------------------

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return placementState(
            context.getLevel(),
            context.getHorizontalDirection(),
            context.getClickedFace(),
            context.getClickedPos(),
            context.getClickLocation()
        );
    }

    /**
     * {@link #placementState(Direction, Direction, BlockPos, Vec3)} plus the neighbour rules: STAIRS bend to the stair
     * facades around them, and a SLOPE placed where solid walls stand on two touching sides turns sideways, its square
     * corner into that corner (the one nearest the click when there are several).
     */
    public BlockState placementState(BlockGetter level, Direction facing, Direction clicked, BlockPos pos, Vec3 hit) {
        var state = placementState(facing, clicked, pos, hit);

        // Stairs go down already bent (a cover is refreshed again once it is really on, see FacadeStairs).
        if (level != null && state.hasProperty(STAIRS_SHAPE)) {
            return state.setValue(STAIRS_SHAPE, FacadeStairs.shapeFor(state, level, pos));
        }

        if (level == null || !state.hasProperty(SIDEWAYS)) {
            return state;
        }

        var corner = wallCorner(level, pos, hit);

        // The TRIANGLE's square corner is at the back-right of its facing: back = the facing, right = clockwise of it.
        return corner == null ? state : state.setValue(FACING, corner).setValue(HALF, Half.BOTTOM).setValue(SIDEWAYS, true);
    }

    /**
     * The corner of {@code pos} with solid walls on both of its sides, as the facing whose back-right it is (the corner
     * between that direction and the next one clockwise), or null when there is none. With several, the one nearest the
     * click.
     */
    private static Direction wallCorner(BlockGetter level, BlockPos pos, Vec3 hit) {
        Direction best = null;
        var bestDistance = Double.MAX_VALUE;

        for (var back : Direction.Plane.HORIZONTAL) {
            var right = back.getClockWise();

            if (!wall(level, pos, back) || !wall(level, pos, right)) {
                continue;
            }

            var cornerX = pos.getX() + 0.5d + 0.5d * (back.getStepX() + right.getStepX());
            var cornerZ = pos.getZ() + 0.5d + 0.5d * (back.getStepZ() + right.getStepZ());
            var distance = (hit.x - cornerX) * (hit.x - cornerX) + (hit.z - cornerZ) * (hit.z - cornerZ);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = back;
            }
        }

        return best;
    }

    /** A solid wall on that side: the neighbour's face towards {@code pos} is a full, sturdy face. */
    private static boolean wall(BlockGetter level, BlockPos pos, Direction side) {
        var neighbour = pos.relative(side);
        return level.getBlockState(neighbour).isFaceSturdy(level, neighbour, side.getOpposite());
    }

    /**
     * The placement rules, shared with covers added to pipes ({@link FacadeCover#tryUseItem}) so a cover orients
     * exactly like a placed facade.
     *
     * @param facing  the placer's horizontal facing
     * @param clicked the face that was clicked
     * @param pos     the block the facade (or covered pipe) occupies
     * @param hit     the exact click point, in world coordinates
     */
    public BlockState placementState(Direction facing, Direction clicked, BlockPos pos, Vec3 hit) {
        var half = clicked == Direction.DOWN
            || (clicked != Direction.UP && hit.y - pos.getY() > 0.5d) ? Half.TOP : Half.BOTTOM;

        if (shape.isCornered()) {
            // Positive = the placer's right-hand side of the block.
            var right = facing.getClockWise();
            var offset = (hit.x - pos.getX() - 0.5d) * right.getStepX() + (hit.z - pos.getZ() - 0.5d) * right.getStepZ();

            if (offset < 0.0d) {
                // Back-left of this facing is back-right of the facing one step counter-clockwise.
                facing = facing.getCounterClockWise();
            }
        }

        return defaultBlockState().setValue(FACING, facing).setValue(HALF, half);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FacadeGeometry.collision(geometryShape(state), geometryFacing(state), state.getValue(HALF));
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FacadeGeometry.collision(geometryShape(state), geometryFacing(state), state.getValue(HALF));
    }

    /**
     * Undisguised: empty, so neighbours always draw the faces you can see through the frame's gaps (and this block's
     * own faces draw like glass). Disguised: the real shape, so it hides neighbour faces and is hidden by them.
     */
    @Override
    protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        // A glass disguise hides nothing behind it, like real glass.
        return state.getValue(DISGUISED) && !isSeeThrough(state)
            ? FacadeGeometry.collision(geometryShape(state), geometryFacing(state), state.getValue(HALF))
            : Shapes.empty();
    }

    @Override
    protected boolean useShapeForLightOcclusion(BlockState state) {
        // Clear glass lets light through; tinted glass stops it like any wall. A facade that gives off light must not
        // use its shape either: the engine holds a block's own light behind any face the shape fills, so a cube
        // facade disguised as a lamp would light nothing.
        var light = state.getValue(LIGHT);
        return state.getValue(DISGUISED) && (light == 0 || light == CLEAR_DARK);
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return !state.getValue(DISGUISED) || state.getValue(LIGHT) == CLEAR;
    }

    /** A see-through frame must not darken the corners of blocks behind it (vanilla glass does the same). */
    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getValue(DISGUISED) && !isSeeThrough(state) ? super.getShadeBrightness(state, level, pos) : 1.0f;
    }

    /**
     * Vanilla mobs use their own pathfinder, not BLib's. The default {@code isPathfindable} reads "not a full collision
     * cube" as walk-through, which would route them into a slope or triangle as if it were air. Vanilla stairs answer
     * false for every type; facades hold no water, so they do the same.
     */
    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    /** A stair facade re-bends as neighbouring stair facades come and go. */
    @Override
    protected BlockState updateShape(
        BlockState state,
        Direction direction,
        BlockState neighborState,
        net.minecraft.world.level.LevelAccessor level,
        BlockPos pos,
        BlockPos neighborPos
    ) {
        if (direction.getAxis().isHorizontal() && state.hasProperty(STAIRS_SHAPE)) {
            return state.setValue(STAIRS_SHAPE, FacadeStairs.shapeFor(state, level, pos));
        }

        return super.updateShape(state, direction, neighborState, level, pos, neighborPos);
    }

    /**
     * Stair covers (on pipes and cables) beside a new stair facade get no neighbour update from the game, so they are
     * refreshed here. Placed stair facades already hear about it through updateShape.
     */
    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);

        // Not while a piston is setting it down: other blocks must not change in the middle of a push.
        if (!movedByPiston && state.hasProperty(STAIRS_SHAPE) && !oldState.is(state.getBlock())) {
            FacadeStairs.refreshAround(level, pos);
        }
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        if (mirror == Mirror.NONE) {
            return state;
        }

        if (state.hasProperty(STAIRS_SHAPE)) {
            // A mirror turns a left-hand bend into a right-hand one, as for vanilla stairs.
            var bend = state.getValue(STAIRS_SHAPE);
            var flipped = switch (bend) {
                case INNER_LEFT -> net.minecraft.world.level.block.state.properties.StairsShape.INNER_RIGHT;
                case INNER_RIGHT -> net.minecraft.world.level.block.state.properties.StairsShape.INNER_LEFT;
                case OUTER_LEFT -> net.minecraft.world.level.block.state.properties.StairsShape.OUTER_RIGHT;
                case OUTER_RIGHT -> net.minecraft.world.level.block.state.properties.StairsShape.OUTER_LEFT;
                case STRAIGHT -> bend;
            };
            return state.setValue(FACING, mirror.mirror(state.getValue(FACING))).setValue(STAIRS_SHAPE, flipped);
        }

        var facing = mirror.mirror(state.getValue(FACING));

        if (geometryShape(state).isCornered()) {
            // A mirror moves a back-right feature to the back-left, which is back-right of the next facing round.
            facing = facing.getCounterClockWise();
        }

        return state.setValue(FACING, facing);
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Disguising
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Whether a block can disguise a facade: a plain model block that is a full opaque cube by vanilla's
     * {@code isSolidRender} test (stone, bricks, planks), or any full-cube {@code TransparentBlock} (glass, stained and
     * tinted glass, other mods' glass built the same way). A glass disguise is see-through ({@link #isSeeThrough}).
     * Excluded: leaves, ice, blocks with a block entity, blocks drawn by a special renderer, and other facades.
     */
    public static boolean canDisguiseAs(BlockState state) {
        return isPlainFullCube(state)
            && (state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
                || state.getBlock() instanceof net.minecraft.world.level.block.TransparentBlock);
    }

    /**
     * The look a held block gives a facade. Stairs give the look of their base block (stone stairs look like stone), a
     * slab gives its double-slab look, and every other block gives its default state. The stairs or slab item is what
     * is used up and handed back, not the full block.
     */
    public static BlockState disguiseOf(Block held) {
        if (held instanceof net.minecraft.world.level.block.StairBlock) {
            var base = ((com.blib.internal.mixin.MixinStairBlock_Accessor) held).blib$getBaseState();

            if (base != null && !base.isAir()) {
                return base;
            }
        }

        var state = held.defaultBlockState();

        if (
            held instanceof net.minecraft.world.level.block.SlabBlock && state.hasProperty(net.minecraft.world.level.block.SlabBlock.TYPE)
        ) {
            return state.setValue(
                net.minecraft.world.level.block.SlabBlock.TYPE,
                net.minecraft.world.level.block.state.properties.SlabType.DOUBLE
            );
        }

        return state;
    }

    /**
     * {@link #disguiseOf(Block)}, turned the way the block would face if this player placed it here, so a block with a
     * front (a furnace) or a grain (a log) faces the right way. Only direction properties are taken from the placement
     * state, so nothing else it may set (powered, lit, waterlogged) comes along.
     */
    public static BlockState disguiseOf(
        Block held,
        ItemStack stack,
        @org.jetbrains.annotations.Nullable Player player,
        InteractionHand hand,
        BlockHitResult hit
    ) {
        var disguise = disguiseOf(held);

        if (player == null || disguise.getBlock() != held) {
            return disguise;
        }

        BlockState placed;

        try {
            placed = held.getStateForPlacement(new BlockPlaceContext(player, hand, stack, hit));
        } catch (RuntimeException e) {
            // Another mod's block that cannot answer away from a real placement: it keeps its default direction.
            return disguise;
        }

        if (placed == null || placed.getBlock() != held) {
            return disguise;
        }

        for (var property : disguise.getProperties()) {
            var type = property.getValueClass();

            if (
                type == Direction.class
                    || type == Direction.Axis.class
                    || type == net.minecraft.core.FrontAndTop.class
                    || property == BlockStateProperties.ROTATION_16
            ) {
                disguise = copy(placed, disguise, property);
            }
        }

        return disguise;
    }

    /**
     * Whether a held block would give a facade the look it already has. The same block counts whichever way it faces,
     * so a log facade can be built up against with more logs instead of being turned. To turn a look, take it off
     * (sneak, empty hand) and put it on again from the side wanted.
     */
    public static boolean sameLook(@org.jetbrains.annotations.Nullable BlockState current, BlockState held) {
        return current != null && current.getBlock() == held.getBlock();
    }

    private static <T extends Comparable<T>> BlockState copy(
        BlockState from,
        BlockState to,
        net.minecraft.world.level.block.state.properties.Property<T> property
    ) {
        return from.hasProperty(property) ? to.setValue(property, from.getValue(property)) : to;
    }

    /**
     * What this facade accepts as a disguise. Default: {@link #canDisguiseAs}. Subclasses may narrow it but should
     * never widen past canDisguiseAs, whose see-through handling covers only opaque blocks and glass.
     */
    public boolean acceptsDisguise(BlockState disguise) {
        return canDisguiseAs(disguise);
    }

    /**
     * Whether this facade can go over other mods' pipes and cables ({@link ExternalFacadeCovers}).
     */
    public boolean coversOtherModsPipes() {
        return true;
    }

    /**
     * A pipe or cable cover takes only fully opaque disguises: its light comes from the pipe block's own state, which
     * cannot tell glass from stone, so a glass cover would block light it should let through.
     */
    public static boolean canDisguiseCoverAs(BlockState state) {
        return isPlainFullCube(state) && state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    private static boolean isPlainFullCube(BlockState state) {
        var block = state.getBlock();

        return !state.isAir()
            && !(block instanceof FacadeBlock)
            && !(block instanceof EntityBlock)
            && state.getRenderShape() == RenderShape.MODEL
            && Block.isShapeFullBlock(state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
    }

    @Override
    protected ItemInteractionResult useItemOn(
        ItemStack stack,
        BlockState state,
        Level level,
        BlockPos pos,
        Player player,
        InteractionHand hand,
        BlockHitResult hit
    ) {
        if (!(stack.getItem() instanceof BlockItem blockItem)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        if (blockItem.getBlock() instanceof FacadeCoverable && blockItem.getBlock().defaultBlockState().hasProperty(FacadeCover.COVER)) {
            return insertCoverable(blockItem.getBlock(), stack, state, level, pos, player);
        }

        var disguise = disguiseOf(blockItem.getBlock(), stack, player, hand, hit);

        if (!acceptsDisguise(disguise)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        // A disguised facade takes a different block as its new disguise and hands the old one back. The same block
        // passes through so it can still be built up against.
        if (state.getValue(DISGUISED)) {
            if (!(level.getBlockEntity(pos) instanceof FacadeBlockEntity facade) || sameLook(facade.getDisguise(), disguise)) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }

            if (!level.isClientSide) {
                var creative = player.getAbilities().instabuild;
                var old = facade.getReturnItem().copy();
                facade.setDisguise(disguise, creative ? ItemStack.EMPTY : stack.copyWithCount(1));
                // Updates the light too (a sea lantern swapped for stone goes dark).
                level.setBlock(pos, withDisguise(state, disguise), Block.UPDATE_ALL);

                if (!creative) {
                    stack.shrink(1);
                }

                if (!old.isEmpty()) {
                    player.getInventory().placeItemBackInInventory(old);
                }

                playDisguise(level, pos, disguise);
                level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
            }

            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        if (!level.isClientSide) {
            // State first: flipping DISGUISED is what makes vanilla create the block entity.
            level.setBlock(pos, withDisguise(state, disguise), Block.UPDATE_ALL);

            if (level.getBlockEntity(pos) instanceof FacadeBlockEntity facade) {
                var creative = player.getAbilities().instabuild;
                facade.setDisguise(disguise, creative ? ItemStack.EMPTY : stack.copyWithCount(1));

                if (!creative) {
                    stack.shrink(1);
                }
            }

            playDisguise(level, pos, disguise);
            level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
        }

        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    /** The disguise block's own place sound, a little lower - used when disguising and when swapping disguises. */
    private static void playDisguise(Level level, BlockPos pos, BlockState disguise) {
        var sound = disguise.getSoundType();
        level.playSound(
            null,
            pos,
            sound.getPlaceSound(),
            SoundSource.BLOCKS,
            (sound.getVolume() + 1.0f) / 2.0f,
            sound.getPitch() * 0.8f
        );
    }

    /**
     * A pipe or cable item on a placed facade: the pipe takes this space and carries the facade as its cover, keeping
     * the facade's shape, pose and disguise. Its connections are worked out from its neighbours, as if just placed.
     */
    private ItemInteractionResult insertCoverable(
        Block coverable,
        ItemStack stack,
        BlockState state,
        Level level,
        BlockPos pos,
        Player player
    ) {
        if (!level.isClientSide) {
            BlockState disguise = null;
            var disguiseItem = ItemStack.EMPTY;

            if (state.getValue(DISGUISED) && level.getBlockEntity(pos) instanceof FacadeBlockEntity facade) {
                disguise = facade.getDisguise();
                // Taken out first, so this facade's own removal does not also drop it.
                disguiseItem = facade.clearDisguise();
            }

            var cover = disguise != null ? FacadeCover.State.DISGUISED : FacadeCover.State.FRAME;
            var placed = Block.updateFromNeighbourShapes(
                coverable.defaultBlockState().setValue(FacadeCover.COVER, cover),
                level,
                pos
            );
            level.setBlock(pos, placed, Block.UPDATE_ALL);
            var holder = FacadeCover.of(level, pos);

            if (holder != null) {
                holder.set(state, getFacadeItem(state), disguise, disguiseItem);
                var entity = level.getBlockEntity(pos);

                if (entity != null) {
                    entity.setChanged();
                    level.sendBlockUpdated(pos, placed, placed, Block.UPDATE_CLIENTS);
                    // A light-block disguise keeps giving light as a cover.
                    com.blib.internal.facade.FacadeCoverLights.changed(level, pos, entity, holder);
                }

                // Neighbouring stairs straightened when the facade block went; re-bend them now the cover is on.
                if (state.hasProperty(STAIRS_SHAPE)) {
                    FacadeStairs.refreshWithNeighbours(level, pos);
                }
            }

            if (!player.getAbilities().instabuild) {
                stack.shrink(1);
            }

            var sound = placed.getSoundType();
            level.playSound(
                null,
                pos,
                sound.getPlaceSound(),
                SoundSource.BLOCKS,
                (sound.getVolume() + 1.0f) / 2.0f,
                sound.getPitch() * 0.8f
            );
            level.gameEvent(player, GameEvent.BLOCK_PLACE, pos);
        }

        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.isSecondaryUseActive() || !state.getValue(DISGUISED)) {
            return InteractionResult.PASS;
        }

        if (!level.isClientSide) {
            var item = level.getBlockEntity(pos) instanceof FacadeBlockEntity facade ? facade.clearDisguise() : ItemStack.EMPTY;
            level.setBlock(pos, withDisguise(state, null), Block.UPDATE_ALL);

            // Same block, so the game keeps the block entity; a bare frame needs none, so it goes too.
            var bare = level.getBlockState(pos);

            if (bare.is(this) && !bare.getValue(DISGUISED)) {
                level.removeBlockEntity(pos);
            }

            if (!item.isEmpty()) {
                player.getInventory().placeItemBackInInventory(item);
            }

            var sound = getSoundType(state);
            level.playSound(
                null,
                pos,
                sound.getBreakSound(),
                SoundSource.BLOCKS,
                (sound.getVolume() + 1.0f) / 2.0f,
                sound.getPitch() * 0.8f
            );
            level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
        }

        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Broken or replaced by another block: drop the stored disguise block. Same-block state changes keep it. */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        // Not on a move (a Sable ship): the disguise travels with the block entity's data. Only a disguised facade has
        // a
        // block entity, and vanilla pistons never push those.
        if (!state.is(newState.getBlock()) && !movedByPiston && level.getBlockEntity(pos) instanceof FacadeBlockEntity facade) {
            var item = facade.getReturnItem();

            if (!item.isEmpty()) {
                Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(), item.copy());
            }
        }

        super.onRemove(state, level, pos, newState, movedByPiston);

        // Stair covers beside a removed stair facade get no neighbour update from the game.
        if (!movedByPiston && state.hasProperty(STAIRS_SHAPE) && !state.is(newState.getBlock())) {
            FacadeStairs.refreshAround(level, pos);
        }
    }

    /** Only a disguised facade needs a block entity. */
    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(DISGUISED) ? blockEntityType.get().create(pos, state) : null;
    }
}
