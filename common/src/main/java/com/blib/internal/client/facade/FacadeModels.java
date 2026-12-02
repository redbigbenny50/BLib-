package com.blib.internal.client.facade;

import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColor;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

import com.blib.api.client.model.v1.facade.FacadeBakedModel;
import com.blib.api.client.model.v1.facade.FacadeCoveredBakedModel;
import com.blib.api.common.block.v1.facade.FacadeBlock;
import com.blib.api.common.block.v1.facade.FacadeBlockEntity;
import com.blib.api.common.block.v1.facade.FacadeCover;
import com.blib.api.common.block.v1.facade.FacadeCoverable;
import com.blib.api.common.block.v1.facade.FacadeShape;

/**
 * Swaps every {@link FacadeBlock}'s baked models (each block state, plus its inventory item) for a facade model, and
 * gives disguised facades their disguise's tint. Driven by each loader's client hooks: NeoForge
 * {@code ModelEvent.ModifyBakingResult} + {@code RegisterColorHandlersEvent.Block}, Fabric
 * {@code ModelModifier.AfterBake} + {@code ColorProviderRegistry}.
 * <p>
 * Each loader installs its own model class through {@link #setModelFactory}, because reading a disguise at render time
 * is loader-specific (NeoForge model data, Fabric's renderer API). The table of facade model locations is rebuilt at
 * every resource reload from the block registry, so any mod's facade blocks are covered with no extra code.
 * </p>
 */
@ApiStatus.Internal
public final class FacadeModels {

    private static volatile Map<ModelResourceLocation, FacadeShape> locations;

    private static volatile BiFunction<BakedModel, FacadeShape, ? extends FacadeBakedModel> factory = FacadeBakedModel::new;

    /** Model locations of covered pipe and cable states (any FacadeCoverable block whose COVER is not NONE). */
    private static volatile Set<ModelResourceLocation> coveredLocations = Set.of();

    private static volatile Function<BakedModel, ? extends FacadeCoveredBakedModel> coveredFactory = FacadeCoveredBakedModel::new;

    /**
     * One covered wrapper per underlying pipe model, not per covered state: covered states match the same multipart
     * selectors as their bare twins, so ~35,000 covered pipe and cable states share a few hundred models. Keyed by
     * identity (baked models never override equals); cleared at each bake.
     */
    private static final Map<BakedModel, FacadeCoveredBakedModel> COVERED_WRAPPERS = new java.util.concurrent.ConcurrentHashMap<>();

    private FacadeModels() {}

    public static void setModelFactory(BiFunction<BakedModel, FacadeShape, ? extends FacadeBakedModel> modelFactory) {
        factory = modelFactory;
    }

    public static void setCoveredModelFactory(Function<BakedModel, ? extends FacadeCoveredBakedModel> modelFactory) {
        coveredFactory = modelFactory;
    }

    /** Call before a bake pass so the table reflects the current registry. */
    public static void beginBake() {
        var table = new HashMap<ModelResourceLocation, FacadeShape>();
        var covered = new HashSet<ModelResourceLocation>();

        // Dec 1 - covers on other mods' pipes: client regions must find their level, and the pipes' colour handlers
        // must answer the cover's disguise tint.
        com.blib.mod.client.facade.ExternalFacadeCoversClient.install();
        wrapExternalColors();

        for (var block : BuiltInRegistries.BLOCK) {
            // Dec 1 - another mod's pipe or cable: EVERY state can carry a cover (it is kept beside the block, not in
            // its state), so every state gets the covered model. Without a cover it draws exactly as before.
            if (com.blib.api.common.block.v1.facade.ExternalFacadeCovers.isCoverable(block)) {
                for (var state : block.getStateDefinition().getPossibleStates()) {
                    covered.add(BlockModelShaper.stateToModelLocation(state));
                }

                continue;
            }

            if (block instanceof FacadeCoverable && block.defaultBlockState().hasProperty(FacadeCover.COVER)) {
                for (var state : block.getStateDefinition().getPossibleStates()) {
                    if (state.getValue(FacadeCover.COVER) != FacadeCover.State.NONE) {
                        covered.add(BlockModelShaper.stateToModelLocation(state));
                    }
                }

                continue;
            }

            if (!(block instanceof FacadeBlock facade)) {
                continue;
            }

            for (var state : block.getStateDefinition().getPossibleStates()) {
                table.put(BlockModelShaper.stateToModelLocation(state), facade.geometryShape(state));
            }

            table.put(ModelResourceLocation.inventory(BuiltInRegistries.BLOCK.getKey(block)), facade.getFacadeShape());
        }

        coveredLocations = Set.copyOf(covered);
        COVERED_WRAPPERS.clear();
        locations = table;
    }

    /**
     * Returns the facade model for a facade location, the covered model for a covered pipe or cable state, or the model
     * unchanged for anything else.
     */
    public static BakedModel wrap(@Nullable ModelResourceLocation id, BakedModel model) {
        if (id == null || model == null || model instanceof FacadeBakedModel || model instanceof FacadeCoveredBakedModel) {
            return model;
        }

        var table = locations;

        if (table == null) {
            beginBake();
            table = locations;
        }

        if (coveredLocations.contains(id)) {
            return COVERED_WRAPPERS.computeIfAbsent(model, base -> coveredFactory.apply(base));
        }

        var shape = table.get(id);

        return shape == null ? model : factory.apply(model, shape);
    }

    /**
     * Dec 1 - wraps each coverable other-mod pipe's OWN colour handler (or none) so it also answers a disguised cover's
     * tint, which arrives with {@link FacadeCoveredBakedModel#EXTERNAL_TINT_OFFSET} added. Registering a handler of our
     * own would throw the pipe's away. Done at each model bake, after every mod has registered its handlers; a pipe
     * already wrapped is left alone.
     */
    private static void wrapExternalColors() {
        var access = colorAccess;

        if (access == null) {
            return;
        }

        for (var block : BuiltInRegistries.BLOCK) {
            if (!com.blib.api.common.block.v1.facade.ExternalFacadeCovers.isCoverable(block)) {
                continue;
            }

            var own = access.get(block);

            // Already wrapped (every reload after the first): read only, so a reload while chunks are drawing never
            // writes to the colour table under them.
            if (own instanceof ExternalCoverColor) {
                continue;
            }

            access.put(block, new ExternalCoverColor(own));
        }
    }

    /** How each loader reads and replaces one block's colour handler (the table differs between loaders). */
    public interface ColorAccess {

        @Nullable
        BlockColor get(net.minecraft.world.level.block.Block block);

        void put(net.minecraft.world.level.block.Block block, BlockColor color);
    }

    private static volatile @Nullable ColorAccess colorAccess;

    public static void setColorAccess(ColorAccess access) {
        colorAccess = access;
    }

    /** A pipe's own colour handler, plus its cover's disguise tint. */
    private record ExternalCoverColor(@Nullable BlockColor own) implements BlockColor {

        @Override
        public int getColor(
            net.minecraft.world.level.block.state.BlockState state,
            @Nullable net.minecraft.world.level.BlockAndTintGetter level,
            @Nullable net.minecraft.core.BlockPos pos,
            int tintIndex
        ) {
            if (tintIndex >= FacadeCoveredBakedModel.EXTERNAL_TINT_OFFSET) {
                if (level == null || pos == null) {
                    return -1;
                }

                var cover = FacadeCover.of(level, pos);
                var disguise = cover == null ? null : cover.getDisguise();

                return disguise == null
                    ? -1
                    : Minecraft.getInstance()
                        .getBlockColors()
                        .getColor(disguise, level, pos, tintIndex - FacadeCoveredBakedModel.EXTERNAL_TINT_OFFSET);
            }

            return own == null ? -1 : own.getColor(state, level, pos, tintIndex);
        }
    }

    /**
     * Every facade block and every block that can carry a facade cover, for colour registration. ⚠ A coverable block
     * gets BLib's handler, so it must not rely on a colour handler of its own (avp_human's pipes and cables have none;
     * their own faces are untinted, and this handler leaves untinted faces alone).
     */
    public static Block[] facadeBlocks() {
        var blocks = new ArrayList<Block>();

        for (var block : BuiltInRegistries.BLOCK) {
            if (block instanceof FacadeBlock || block instanceof FacadeCoverable) {
                blocks.add(block);
            }
        }

        return blocks.toArray(new Block[0]);
    }

    /**
     * A disguised facade (or disguised cover) takes its disguise's colour for each tinted texture (grass, leaves,
     * water-tinted blocks); the frame itself is never tinted. Disguise quads keep the disguise's own tint indices, so
     * this answers them in kind.
     */
    public static BlockColor disguiseColor() {
        return (state, level, pos, tintIndex) -> {
            if (tintIndex < 0 || level == null || pos == null) {
                return -1;
            }

            if (level.getBlockEntity(pos) instanceof FacadeBlockEntity facade && facade.getDisguise() != null) {
                return Minecraft.getInstance().getBlockColors().getColor(facade.getDisguise(), level, pos, tintIndex);
            }

            // A disguised cover on a pipe or cable.
            var cover = FacadeCover.of(level, pos);

            if (cover != null && cover.getDisguise() != null) {
                return Minecraft.getInstance().getBlockColors().getColor(cover.getDisguise(), level, pos, tintIndex);
            }

            return -1;
        };
    }
}
