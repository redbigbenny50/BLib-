package com.blib.api.client.model.v1.facade;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.blib.api.common.block.v1.facade.FacadeBlock;
import com.blib.api.common.block.v1.facade.FacadeGeometry;
import com.blib.api.common.block.v1.facade.FacadeShape;

/**
 * ⭐ THE GENERATED FACADE MODEL. Slopes, corners and triangles need angled and triangular faces, which JSON block models
 * cannot express (elements are boxes, rotated only in 22.5 degree steps), so the faces are built in code from
 * {@link FacadeGeometry}.
 * <p>
 * BLib swaps this in automatically for every {@link FacadeBlock} at model bake, on both loaders. The mod only supplies
 * an ordinary blockstate file pointing at a simple cube model whose {@code particle} texture is the frame texture.
 * </p>
 * <p>
 * <b>Two looks.</b> {@link #getQuads(BlockState, Direction, RandomSource)} is the plain frame, which is all vanilla's
 * model API can ask for. The disguise needs the block's position, so each loader's subclass reads it from the world and
 * calls {@link #getDisguiseQuads}: NeoForge through model data, Fabric through its renderer API.
 * </p>
 */
public class FacadeBakedModel implements BakedModel {

    /** Faces with no flush side are drawn regardless of neighbours; they live in the extra 7th slot. */
    protected static final int UNCULLED = 6;

    /** Disguise looks are fixed per block, so a fixed seed keeps weighted models (stone, dirt) from flickering. */
    private static final long DISGUISE_SEED = 42L;

    private final BakedModel original;

    private final FacadeShape shape;

    private final TextureAtlasSprite sprite;

    /** Frame quads: [facing * 2 + half][side or UNCULLED], built on first use. */
    @SuppressWarnings("unchecked")
    private final List<BakedQuad>[][] quads = (List<BakedQuad>[][]) new List[8][];

    /** Disguise quads per disguise state, same layout. Rebuilt with the model on every resource reload. */
    private final Map<BlockState, List<BakedQuad>[][]> disguiseQuads = new ConcurrentHashMap<>();

    public FacadeBakedModel(BakedModel original, FacadeShape shape) {
        this.original = original;
        this.shape = shape;
        this.sprite = original.getParticleIcon();
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random) {
        var pose = pose(state);
        var bySide = framePose(pose);

        return bySide[side == null ? UNCULLED : side.get3DDataValue()];
    }

    /**
     * The facade's faces textured from {@code disguise}'s own model: each face takes every quad the disguise has on the
     * side it faces (so overlays such as a grass side's green layer come along), with that quad's texture and tint.
     */
    public List<BakedQuad> getDisguiseQuads(BlockState state, BlockState disguise, @Nullable Direction side) {
        var pose = pose(state);
        var byPose = disguiseQuads.computeIfAbsent(disguise, key -> newPoseArray());
        var bySide = byPose[pose];

        if (bySide == null) {
            bySide = buildDisguise(pose, disguise);
            byPose[pose] = bySide;
        }

        return bySide[side == null ? UNCULLED : side.get3DDataValue()];
    }

    /** The disguise's own model, for loaders that need its render layer or particle. */
    public static BakedModel disguiseModel(BlockState disguise) {
        return Minecraft.getInstance().getBlockRenderer().getBlockModel(disguise);
    }

    /** facing * 2 + half; the item (no state) uses the pose vanilla's stairs item uses: facing east, right side up. */
    private static int pose(@Nullable BlockState state) {
        if (state != null && state.getBlock() instanceof FacadeBlock facade) {
            // Dec 6 - the facing the shape is posed with, which for a stair bent left is not the state's own.
            return facade.geometryFacing(state).get2DDataValue() * 2 + (state.getValue(FacadeBlock.HALF) == Half.TOP ? 1 : 0);
        }

        return Direction.EAST.get2DDataValue() * 2;
    }

    private static Direction poseFacing(int pose) {
        return Direction.from2DDataValue(pose / 2);
    }

    private static Half poseHalf(int pose) {
        return (pose & 1) == 1 ? Half.TOP : Half.BOTTOM;
    }

    private List<BakedQuad>[] framePose(int pose) {
        var cached = quads[pose];

        if (cached != null) {
            return cached;
        }

        // Chunk builders call this from several threads; a race only builds the same immutable lists twice.
        var lists = newSideLists();

        for (var face : FacadeGeometry.faces(shape, poseFacing(pose), poseHalf(pose))) {
            lists.get(slot(face)).add(bake(face, sprite, -1, true));
        }

        var built = freeze(lists);
        quads[pose] = built;

        return built;
    }

    private List<BakedQuad>[] buildDisguise(int pose, BlockState disguise) {
        var model = disguiseModel(disguise);
        var lists = newSideLists();

        for (var face : FacadeGeometry.faces(shape, poseFacing(pose), poseHalf(pose))) {
            var sources = sideQuads(model, disguise, face.textureSide());

            if (sources.isEmpty()) {
                lists.get(slot(face)).add(bake(face, model.getParticleIcon(), -1, true));
                continue;
            }

            for (var source : sources) {
                lists.get(slot(face)).add(bake(face, source.getSprite(), source.getTintIndex(), source.isShade()));
            }
        }

        return freeze(lists);
    }

    /** The disguise model's quads for one side: its culled quads for that side, else its unculled ones facing it. */
    private static List<BakedQuad> sideQuads(BakedModel model, BlockState disguise, Direction side) {
        var culled = model.getQuads(disguise, side, RandomSource.create(DISGUISE_SEED));

        if (!culled.isEmpty()) {
            return culled;
        }

        var facing = new ArrayList<BakedQuad>();

        for (var quad : model.getQuads(disguise, null, RandomSource.create(DISGUISE_SEED))) {
            if (quad.getDirection() == side) {
                facing.add(quad);
            }
        }

        return facing;
    }

    private static int slot(FacadeGeometry.FacadeFace face) {
        return face.cull() == null ? UNCULLED : face.cull().get3DDataValue();
    }

    private static List<List<BakedQuad>> newSideLists() {
        var lists = new ArrayList<List<BakedQuad>>(7);

        for (var i = 0; i < 7; i++) {
            lists.add(new ArrayList<>());
        }

        return lists;
    }

    @SuppressWarnings("unchecked")
    private static List<BakedQuad>[] freeze(List<List<BakedQuad>> lists) {
        var built = (List<BakedQuad>[]) new List[7];

        for (var i = 0; i < 7; i++) {
            built[i] = List.copyOf(lists.get(i));
        }

        return built;
    }

    @SuppressWarnings("unchecked")
    private static List<BakedQuad>[][] newPoseArray() {
        return (List<BakedQuad>[][]) new List[8][];
    }

    /**
     * One face as a quad in vanilla's BLOCK vertex layout: position (3 floats), colour, texture u/v, light, normal.
     * Triangles repeat one vertex, which every renderer draws as a triangle.
     * <p>
     * ⚠ Nov 19 - the corners are written in the order {@link FacadeGeometry} hands them over, which is the order
     * vanilla's own block models use for that side. Do not reorder them here: smooth lighting gives each corner its
     * light by its number (see {@code FacadeGeometry.inVanillaCornerOrder} - a facade wall indoors showed a light step
     * at every block edge when that order was wrong).
     * </p>
     */
    public static BakedQuad bake(FacadeGeometry.FacadeFace face, TextureAtlasSprite sprite, int tintIndex, boolean shade) {
        var data = new int[32];
        var xyz = face.xyz();
        var uv = face.uv();
        var n = face.normal();
        var packedNormal = ((int) (n[0] * 127.0f) & 0xFF) | (((int) (n[1] * 127.0f) & 0xFF) << 8) | (((int) (n[2] * 127.0f) & 0xFF) << 16);

        for (var i = 0; i < 4; i++) {
            var offset = i * 8;
            data[offset] = Float.floatToRawIntBits(xyz[i * 3]);
            data[offset + 1] = Float.floatToRawIntBits(xyz[i * 3 + 1]);
            data[offset + 2] = Float.floatToRawIntBits(xyz[i * 3 + 2]);
            data[offset + 3] = -1;
            data[offset + 4] = Float.floatToRawIntBits(sprite.getU(uv[i * 2]));
            data[offset + 5] = Float.floatToRawIntBits(sprite.getV(uv[i * 2 + 1]));
            data[offset + 6] = 0;
            data[offset + 7] = packedNormal;
        }

        return new BakedQuad(data, tintIndex, face.shade(), sprite, shade);
    }

    public FacadeShape getFacadeShape() {
        return shape;
    }

    @Override
    public boolean useAmbientOcclusion() {
        return original.useAmbientOcclusion();
    }

    @Override
    public boolean isGui3d() {
        return true;
    }

    @Override
    public boolean usesBlockLight() {
        return true;
    }

    @Override
    public boolean isCustomRenderer() {
        return false;
    }

    @Override
    public TextureAtlasSprite getParticleIcon() {
        return sprite;
    }

    @Override
    public ItemTransforms getTransforms() {
        return original.getTransforms();
    }

    @Override
    public ItemOverrides getOverrides() {
        return ItemOverrides.EMPTY;
    }
}
