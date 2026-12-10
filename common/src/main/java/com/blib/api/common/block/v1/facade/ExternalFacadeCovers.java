package com.blib.api.common.block.v1.facade;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;

import com.blib.api.BLibAPI;
import com.blib.internal.facade.ExternalFacadeCoverLevel;
import com.blib.internal.mixin.MixinPathNavigationRegion_Accessor;
import com.blib.mod.BLib;
import com.blib.mod.common.network.packet.S2CExternalFacadeCoversPayload;

/**
 * Facade covers on other mods' pipes and cables (facades with {@link FacadeBlock#coversOtherModsPipes} true). The cover
 * is kept per position in level saved data and synced with the chunk, so the pipe stays the block and its network never
 * notices; otherwise it behaves like a cover on a BLib-aware pipe. Which blocks: a built-in list plus
 * {@code config/blib-facade-pipes.txt} (a file, not a tag, because models are built before tags arrive); server and
 * clients need the same file.
 */
public final class ExternalFacadeCovers {

    /** Spots relit by the old-save light fix this session, per level, so each is relit once (see the chunk send). */
    private static final java.util.Map<Level, it.unimi.dsi.fastutil.longs.LongSet> RELIT_ONCE =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * Patterns are block ids, {@code *} matching anything; one without a namespace matches every namespace.
     */
    private static final List<String> BUILT_IN = List.of(
        // Create - the open pipes. Encased pipes are already full blocks.
        "create:fluid_pipe",
        "create:glass_fluid_pipe",
        "create:smart_fluid_pipe",
        // Pipez
        "pipez:*_pipe",
        // Oritech - pipes, their machine-joined forms and the superconductor. Framed and duct forms are full blocks.
        "oritech:*_pipe",
        "oritech:*_pipe_connection",
        "oritech:superconductor",
        "oritech:superconductor_connection",
        // Refined Storage 2 - cables and the cable-shaped devices, every colour.
        "refinedstorage:*cable",
        "refinedstorage:*importer",
        "refinedstorage:*exporter",
        "refinedstorage:*constructor",
        "refinedstorage:*destructor",
        "refinedstorage:*external_storage",
        // Stellaris
        "stellaris:cable",
        "stellaris:cable_t*",
        "stellaris:pipe_t*",
        // Ad Astra - steel and desh cables, desh and ostrum fluid pipes. Its ducts are already full blocks.
        "ad_astra:*_cable",
        "ad_astra:*_fluid_pipe",
        // Common tech mods.
        "mekanism:*_cable",
        "mekanism:*_conductor",
        "mekanism:*_pipe",
        "mekanism:*_tube",
        "mekanism:*_transporter",
        "mekanism_extras:*_cable",
        "mekanism_extras:*_conductor",
        "mekanism_extras:*_pipe",
        "mekanism_extras:*_tube",
        "mekanism_extras:*_transporter",
        "thermal:*_duct",
        "thermal:*_duct_windowed",
        "ae2:cable_bus",
        "refinedstorage:cable",
        "computercraft:cable",
        "powah:energy_cable_*",
        "pneumaticcraft:*_tube",
        "prettypipes:pipe",
        "ppfluids:fluid_pipe",
        "cyclic:*_pipe",
        "toms_storage:inventory_cable",
        "modern_industrialization:pipe",
        "gtceu:*wire",
        "gtceu:*pipe",
        "enderio:conduit",
        "embers:*_pipe",
        "elementalcraft:elementpipe*"
    );

    /** Never covered even when a pattern above matches: these are already full blocks. */
    private static final List<String> BUILT_IN_DENIED = List.of(
        "oritech:framed_*",
        "oritech:reactor_*",
        "*_duct_block",
        "create:encased_*"
    );

    private static final String CONFIG_FILE = "blib-facade-pipes.txt";

    private static final String SAVE_NAME = "blib_external_facade_covers";

    /**
     * Patterns by the namespace they name, plus those for any namespace under "*". Startup checks every block in the
     * game once, so each block tries only its own mod's few patterns instead of all of them.
     */
    private static volatile @Nullable Map<String, List<Pattern>> allowed;

    private static volatile @Nullable Map<String, List<Pattern>> denied;

    private static final Map<Block, Boolean> COVERABLE = new ConcurrentHashMap<>();

    /**
     * Client chunk-render regions (vanilla's, Sodium's) are not levels; the client sets this to find the client level
     * behind one. Null on a dedicated server.
     */
    private static volatile @Nullable Function<BlockGetter, @Nullable Level> clientRegionLevel;

    private ExternalFacadeCovers() {}

    // -----------------------------------------------------------------------------------------------------------------
    // Which blocks can carry a cover
    // -----------------------------------------------------------------------------------------------------------------

    /** True when this block is another mod's pipe or cable that a plastic facade may cover. */
    public static boolean isCoverable(Block block) {
        var cached = COVERABLE.get(block);

        if (cached != null) {
            return cached;
        }

        if (block instanceof FacadeBlock || block instanceof FacadeCoverable || block == Blocks.AIR) {
            COVERABLE.put(block, false);
            return false;
        }

        var key = BuiltInRegistries.BLOCK.getKey(block);

        // Not registered yet (the default-key answer is air): decide later, never cache a wrong "no".
        if (key.equals(BuiltInRegistries.BLOCK.getDefaultKey())) {
            return false;
        }

        var result = matches(key.toString());
        COVERABLE.put(block, result);
        return result;
    }

    private static boolean matches(String id) {
        loadPatterns();
        var namespace = id.substring(0, id.indexOf(':'));
        return !anyMatch(denied, namespace, id) && anyMatch(allowed, namespace, id);
    }

    private static boolean anyMatch(Map<String, List<Pattern>> patterns, String namespace, String id) {
        for (var key : new String[] { namespace, "*" }) {
            var list = patterns.get(key);

            if (list != null) {
                for (var pattern : list) {
                    if (pattern.matcher(id).matches()) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private static synchronized void loadPatterns() {
        if (allowed != null && denied != null) {
            return;
        }

        var allow = new java.util.HashMap<String, List<Pattern>>();
        var deny = new java.util.HashMap<String, List<Pattern>>();
        BUILT_IN.forEach(line -> addPattern(allow, line));
        BUILT_IN_DENIED.forEach(line -> addPattern(deny, line));

        try {
            var file = BLibAPI.getGameDirectory().resolve("config").resolve(CONFIG_FILE);

            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(
                    file,
                    """
                        # Other mods' pipes and cables that plastic facades can cover.
                        # One block id per line. * is a wildcard (mekanism:*_cable). An id with no namespace matches every mod.
                        # Start a line with ! to stop a block being covered (!oritech:framed_*).
                        # The built-in list (Create, Pipez, Oritech, Refined Storage, Stellaris, Mekanism, Thermal, AE2 and
                        # more) always applies; this file adds to it.
                        # The server and every player need the SAME file - a player missing a line will not see that cover.
                        """,
                    StandardCharsets.UTF_8
                );
            }

            for (var raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                var line = raw.trim();

                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }

                if (line.startsWith("!")) {
                    addPattern(deny, line.substring(1).trim());
                } else {
                    addPattern(allow, line);
                }
            }
        } catch (IOException | RuntimeException e) {
            BLib.LOGGER.warn("Facade pipe list: could not read config/{} ({}); using the built-in list only", CONFIG_FILE, e.toString());
        }

        denied = Map.copyOf(deny);
        allowed = Map.copyOf(allow);
    }

    private static void addPattern(Map<String, List<Pattern>> into, String text) {
        if (text.isEmpty()) {
            return;
        }

        var id = text.contains(":") ? text : "*:" + text;
        var namespace = id.substring(0, id.indexOf(':'));
        var key = namespace.contains("*") ? "*" : namespace;
        into.computeIfAbsent(key, k -> new ArrayList<>()).add(glob(id));
    }

    private static Pattern glob(String id) {
        var regex = new StringBuilder();

        for (var part : id.split("\\*", -1)) {
            if (!regex.isEmpty()) {
                regex.append(".*");
            }

            regex.append(Pattern.quote(part));
        }

        return Pattern.compile(regex.toString());
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Where the covers are kept
    // -----------------------------------------------------------------------------------------------------------------

    /** One level's covers, by position. Read from render, light and path threads, so concurrent. */
    public static final class Store {

        private final Map<Long, FacadeCover> covers = new ConcurrentHashMap<>();

        private final Map<Long, Set<Long>> byChunk = new ConcurrentHashMap<>();

        public @Nullable FacadeCover get(BlockPos pos) {
            return covers.isEmpty() ? null : covers.get(pos.asLong());
        }

        /** By packed position, for the lighting thread. */
        public @Nullable FacadeCover get(long pos) {
            return covers.isEmpty() ? null : covers.get(pos);
        }

        void put(long pos, FacadeCover cover) {
            covers.put(pos, cover);
            byChunk.computeIfAbsent(chunkOf(pos), k -> ConcurrentHashMap.newKeySet()).add(pos);
        }

        @Nullable
        FacadeCover remove(long pos) {
            var removed = covers.remove(pos);
            var chunk = byChunk.get(chunkOf(pos));

            if (chunk != null) {
                chunk.remove(pos);

                if (chunk.isEmpty()) {
                    byChunk.remove(chunkOf(pos));
                }
            }

            return removed;
        }

        List<Long> inChunk(long chunk) {
            var set = byChunk.get(chunk);
            return set == null ? List.of() : List.copyOf(set);
        }

        void clearChunk(long chunk) {
            var set = byChunk.remove(chunk);

            if (set != null) {
                set.forEach(covers::remove);
            }
        }

        private static long chunkOf(long pos) {
            return ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4);
        }
    }

    /** The server's saved copy, one per level. */
    private static final class Saved extends SavedData {

        private final Store store = new Store();

        /**
         * Saved covers that did not read back (their facade block's mod is not installed), kept as saved and written
         * back, so they return with the mod. They used to be dropped from the file at the next cover change.
         */
        private final ListTag unread = new ListTag();

        private static Saved load(CompoundTag tag, HolderLookup.Provider registries) {
            var saved = new Saved();

            for (var element : tag.getList("Covers", Tag.TAG_COMPOUND)) {
                var entry = (CompoundTag) element;
                var pos = entry.getLong("Pos");
                var cover = new FacadeCover();
                cover.load(entry, registries);

                if (!cover.isPresent()) {
                    saved.unread.add(entry.copy());
                } else if (!saved.store.covers.containsKey(pos)) {
                    // A kept entry whose spot got a new cover since stays behind the new one.
                    saved.store.put(pos, cover);
                }
            }

            return saved;
        }

        @Override
        public @NotNull CompoundTag save(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider registries) {
            var list = new ListTag();

            store.covers.forEach((pos, cover) -> {
                var entry = new CompoundTag();
                entry.putLong("Pos", pos);
                cover.save(entry, registries);
                list.add(entry);
            });

            for (var entry : unread) {
                if (!store.covers.containsKey(((CompoundTag) entry).getLong("Pos"))) {
                    list.add(entry.copy());
                }
            }

            tag.put("Covers", list);
            return tag;
        }
    }

    private static final SavedData.Factory<Saved> FACTORY = new SavedData.Factory<>(Saved::new, Saved::load, null);

    /** The covers of a level: the server's saved ones, or on a client the ones it has been sent. */
    public static @Nullable Store store(Level level) {
        var holder = (ExternalFacadeCoverLevel) level;
        var store = holder.blib$getExternalFacadeCovers();

        if (store != null) {
            return store;
        }

        if (level instanceof ServerLevel serverLevel) {
            // Saved data may only be opened on the server thread. A light or worker thread that asks first sees no
            // covers until the server thread opens it (it does on the first chunk it sends).
            if (!serverLevel.getServer().isSameThread()) {
                return null;
            }

            store = serverLevel.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME).store;
            holder.blib$setExternalFacadeCovers(store);
            return store;
        }

        // A client level is asked from the main thread and chunk-render threads at once; two threads each making a
        // store would lose whatever the losing one was given. One store per level, made under a lock.
        synchronized (holder) {
            store = holder.blib$getExternalFacadeCovers();

            if (store == null) {
                store = new Store();
                holder.blib$setExternalFacadeCovers(store);
            }
        }

        return store;
    }

    /** The cover on another mod's pipe at this position, or null. */
    public static @Nullable FacadeCover get(@Nullable BlockGetter getter, BlockPos pos) {
        var level = levelOf(getter);

        if (level == null) {
            return null;
        }

        var store = store(level);
        return store == null ? null : store.get(pos);
    }

    static @Nullable Level levelOf(@Nullable BlockGetter getter) {
        if (getter == null || getter instanceof EmptyBlockGetter || getter instanceof WorldGenRegion) {
            return null;
        }

        if (getter instanceof Level level) {
            return level;
        }

        if (getter instanceof LevelChunk chunk) {
            return chunk.getLevel();
        }

        if (getter instanceof PathNavigationRegion region) {
            return ((MixinPathNavigationRegion_Accessor) region).blib$getLevel();
        }

        var client = clientRegionLevel;
        return client == null ? null : client.apply(getter);
    }

    /** Client only: how to find the level behind a chunk-render region. */
    public static void setClientRegionLevel(Function<BlockGetter, @Nullable Level> resolver) {
        clientRegionLevel = resolver;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Shapes and light (called from MixinBlockStateBase_ExternalFacadeCover, only for coverable blocks)
    // -----------------------------------------------------------------------------------------------------------------

    private static final ThreadLocal<Boolean> RAW = ThreadLocal.withInitial(() -> Boolean.FALSE);

    /** True while asking a pipe for its own shape, so the mixin leaves the cover out. */
    public static boolean isAskingRawShape() {
        return RAW.get();
    }

    /** The pipe's own outline, without its cover. */
    public static VoxelShape rawShape(BlockState state, BlockGetter level, BlockPos pos) {
        RAW.set(Boolean.TRUE);

        try {
            return state.getShape(level, pos);
        } finally {
            RAW.set(Boolean.FALSE);
        }
    }

    /** The pipe's shape with the cover added, or the pipe's own when it has no cover. */
    public static VoxelShape withCover(VoxelShape pipe, @Nullable BlockGetter level, BlockPos pos) {
        var cover = get(level, pos);
        return cover == null || !cover.isPresent() ? pipe : cover.unionWith(pipe);
    }

    /**
     * Whether the cover here blocks light: only a full-block cover in a solid disguise ({@link FacadeCover#isWall}).
     */
    public static boolean blocksLight(@Nullable BlockGetter level, BlockPos pos) {
        var cover = get(level, pos);
        return cover != null && cover.isWall();
    }

    /**
     * For vanilla's pathfinder, which decides a block's path type from its state alone: a covered pipe answers as its
     * facade would, so mobs path round a full cover and onto a slab one. Uncovered, the pipe answers as itself.
     */
    public static BlockState pathState(BlockState state, BlockGetter level, BlockPos pos) {
        var cover = get(level, pos);
        var facade = cover == null ? null : cover.getFacade();
        return facade == null ? state : facade;
    }

    /** Whether the pipe itself is drawn under its cover (see {@link FacadeCover#hides}). */
    public static boolean hidesPipe(FacadeCover cover, BlockState state, BlockGetter level, BlockPos pos) {
        return cover.hides(rawShape(state, level, pos));
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Players: putting a cover on, disguising it, taking the disguise back, breaking it off
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Right-click on another mod's pipe, called before the pipe's own handling. Returns null to let the click through.
     * The same rules as BLib-aware pipes ({@link FacadeCover#tryUseItem}): a facade puts a cover on; a solid block
     * disguises it, or swaps the disguise and hands the old one back; sneak with empty hands takes the disguise back.
     * Sneaking with an item in hand passes through, so a facade can still be placed against the pipe.
     */
    public static @Nullable InteractionResult onUse(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
        if (player.isSpectator() || !player.mayBuild()) {
            return null;
        }

        var pos = hit.getBlockPos();
        var state = level.getBlockState(pos);

        if (!isCoverable(state.getBlock())) {
            return null;
        }

        var stack = player.getItemInHand(hand);
        var current = get(level, pos);
        var creative = player.getAbilities().instabuild;

        if (stack.isEmpty()) {
            if (hand == InteractionHand.MAIN_HAND && player.isSecondaryUseActive() && current != null && current.getDisguise() != null) {
                if (level instanceof ServerLevel serverLevel) {
                    var old = current.disguiseItem().copy();
                    var next = new FacadeCover();
                    next.set(current.getFacade(), current.facadeItem(), null, ItemStack.EMPTY);
                    put(serverLevel, pos, next);

                    if (!old.isEmpty()) {
                        player.getInventory().placeItemBackInInventory(old);
                    }

                    FacadeCover.playBreak(level, pos, current.getFacade(), player);
                }

                return InteractionResult.sidedSuccess(level.isClientSide);
            }

            return null;
        }

        if (player.isSecondaryUseActive() || !(stack.getItem() instanceof BlockItem blockItem)) {
            return null;
        }

        if (blockItem.getBlock() instanceof FacadeBlock facadeBlock) {
            if (current != null || !facadeBlock.coversOtherModsPipes()) {
                return null;
            }

            var facadeState = facadeBlock.placementState(level, player.getDirection(), hit.getDirection(), pos, hit.getLocation());

            // Never box a player or mob in: like placing any block, refuse when someone stands in the cover's space.
            if (!level.isUnobstructed(facadeState, pos, net.minecraft.world.phys.shapes.CollisionContext.of(player))) {
                return null;
            }

            if (level instanceof ServerLevel serverLevel) {
                var cover = new FacadeCover();
                cover.set(facadeState, creative ? ItemStack.EMPTY : stack.copyWithCount(1), null, ItemStack.EMPTY);
                put(serverLevel, pos, cover);

                if (!creative) {
                    stack.shrink(1);
                }

                FacadeCover.playPlace(level, pos, facadeState, player);

                // A stair cover bends to the stairs around it, and they to it.
                if (FacadeStairs.isStairs(facadeState)) {
                    FacadeStairs.refreshWithNeighbours(level, pos);
                }
            }

            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // Stairs and slabs give the look of the block they are made from; a block with a front faces the player as
        // it would when placed.
        var disguise = FacadeBlock.disguiseOf(blockItem.getBlock(), stack, player, hand, hit);

        if (
            current == null
                || current.getFacade() == null
                || !FacadeBlock.canDisguiseCoverAs(disguise)
                || FacadeBlock.sameLook(current.getDisguise(), disguise)
        ) {
            return null;
        }

        if (level instanceof ServerLevel serverLevel) {
            var old = current.disguiseItem().copy();
            var next = new FacadeCover();
            next.set(current.getFacade(), current.facadeItem(), disguise, creative ? ItemStack.EMPTY : stack.copyWithCount(1));
            put(serverLevel, pos, next);

            if (!creative) {
                stack.shrink(1);
            }

            if (!old.isEmpty()) {
                player.getInventory().placeItemBackInInventory(old);
            }

            FacadeCover.playPlace(level, pos, disguise, player);
        }

        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Breaking a covered pipe takes the cover off and leaves the pipe. True when the break was used up doing that. */
    static boolean tryBreak(Level level, BlockPos pos, @Nullable Player player) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return false;
        }

        var cover = get(level, pos);

        if (cover == null) {
            return false;
        }

        drop(level, pos, cover);
        remove(serverLevel, pos);
        FacadeCover.playBreak(level, pos, cover.getFacade(), player);

        // Neighbouring stairs straighten now this stair cover is gone.
        if (FacadeStairs.isStairs(cover.getFacade())) {
            FacadeStairs.refreshAround(level, pos);
        }

        return true;
    }

    /** The pipe itself is gone (broken, exploded, replaced by another block): its cover drops. */
    public static void onPipeRemoved(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }

        var cover = get(level, pos);

        if (cover != null) {
            drop(level, pos, cover);
            remove(serverLevel, pos);

            if (FacadeStairs.isStairs(cover.getFacade())) {
                FacadeStairs.refreshAround(level, pos);
            }
        }
    }

    /**
     * Replaces the cover at {@code pos} with its stair facade bent another way. A stored cover is never changed in
     * place (its shapes are cached for good), so the bent one goes in as a new cover.
     */
    static void reshape(ServerLevel level, BlockPos pos, FacadeCover cover, BlockState bent) {
        var next = turned(cover, bent);

        if (next != cover) {
            put(level, pos, next);
        }
    }

    private static void drop(Level level, BlockPos pos, FacadeCover cover) {
        if (!cover.facadeItem().isEmpty()) {
            Block.popResource(level, pos, cover.facadeItem().copy());
        }

        if (!cover.disguiseItem().isEmpty()) {
            Block.popResource(level, pos, cover.disguiseItem().copy());
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Changing covers, and keeping players in step
    // -----------------------------------------------------------------------------------------------------------------

    private static void put(ServerLevel level, BlockPos pos, FacadeCover cover) {
        var saved = level.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
        ((ExternalFacadeCoverLevel) level).blib$setExternalFacadeCovers(saved.store);
        saved.store.put(pos.asLong(), cover);
        saved.setDirty();
        changed(level, pos, cover);
    }

    private static void remove(ServerLevel level, BlockPos pos) {
        var saved = level.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
        ((ExternalFacadeCoverLevel) level).blib$setExternalFacadeCovers(saved.store);
        saved.store.remove(pos.asLong());
        saved.setDirty();
        changed(level, pos, null);
    }

    private static void changed(ServerLevel level, BlockPos pos, @Nullable FacadeCover cover) {
        var payload = S2CExternalFacadeCoversPayload.single(pos.asLong(), cover);
        var watching = level.getChunkSource().chunkMap.getPlayers(new ChunkPos(pos), false);

        // A pipe on a Sable / Create Aeronautics ship sits in a plot chunk far from the players looking at it, which
        // vanilla never lists as watched. With nobody watching, everyone in the dimension gets this small update.
        if (watching.isEmpty()) {
            for (var player : level.players()) {
                BLib.MOD.networking().sendToClient(player, payload);
            }
        } else {
            for (var player : watching) {
                BLib.MOD.networking().sendToClient(player, payload);
            }
        }
        // The cover changes the pipe's collision and light without a block change, so do what a block change does:
        // light, vanilla's path-type cache and mobs' current paths (sendBlockUpdated), and BLib's terrain caches.
        com.blib.internal.facade.FacadeCoverLights.relight(level, pos);
        var state = level.getBlockState(pos);
        level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
        com.blib.api.common.pathfinding.v1.cache.BlockChangeLog.record(level, pos);
        com.blib.api.common.pathfinding.v1.cache.TerrainCacheRegistry.onBlockChanged(level, pos);
    }

    /** A chunk has just been sent to a player: send its covers after it (nothing when it has none). */
    public static void onChunkSent(ServerPlayer player, ServerLevel level, LevelChunk chunk) {
        var payload = payloadForChunk(level, chunk);

        if (payload != null) {
            BLib.MOD.networking().sendToClient(player, payload);
        }
    }

    /**
     * The covers of one chunk, ready to send after it, or null when it has none. Also used by Sable, which sends the
     * chunks of its sub-levels (Create Aeronautics ships) through its own sender.
     */
    public static @Nullable S2CExternalFacadeCoversPayload payloadForChunk(ServerLevel level, LevelChunk chunk) {
        var store = store(level);

        if (store == null) {
            return null;
        }

        var positions = store.inChunk(chunk.getPos().toLong());

        if (positions.isEmpty()) {
            return null;
        }

        var entries = new ArrayList<S2CExternalFacadeCoversPayload.Entry>(positions.size());

        for (var pos : positions) {
            var cover = store.covers.get(pos);

            if (cover == null) {
                continue;
            }

            var blockPos = BlockPos.of(pos);

            // The pipe went without telling us (its mod was removed, or a tool wrote the chunk directly): give the
            // cover's items back where it stood and forget it, so nothing is lost and nothing lingers.
            if (!isCoverable(chunk.getBlockState(blockPos).getBlock())) {
                drop(level, blockPos, cover);
                store.remove(pos);
                level.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME).setDirty();
                continue;
            }

            // Covers saved before covers gave off light have too low a saved light level; relight them once. A cover
            // whose light is already right costs one light read.
            var light = com.blib.internal.facade.FacadeCoverLights.lightOf(cover);

            if (light > 0 && level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, blockPos) < light) {
                level.getChunkSource().getLightEngine().checkBlock(blockPos);
            } else if (
                com.blib.internal.facade.FacadeCoverLights.savedAsWall(level, blockPos, cover)
                    && RELIT_ONCE.computeIfAbsent(level, $ -> new it.unimi.dsi.fastutil.longs.LongOpenHashSet()).add(pos)
            ) {
                // A stair, slab or slope cover saved when every disguised cover counted as a wall: dark inside. Once
                // per spot per session: a cover in real darkness reads the same, and would be relit on every send.
                com.blib.internal.facade.FacadeCoverLights.relight(level, blockPos);
            } else if (
                cover.getDisguise() != null
                    && !cover.isWall()
                    && com.blib.internal.facade.FacadeCoverLights.fixSkyColumn(level, blockPos)
            ) {
                // The game took it for a wall when it worked out where sky light starts in this column (see
                // FacadeCoverLights.note).
                level.getChunkSource().getLightEngine().checkBlock(blockPos);
            }

            entries.add(S2CExternalFacadeCoversPayload.entry(pos, cover));
        }

        return entries.isEmpty() ? null : new S2CExternalFacadeCoversPayload(entries);
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Moving pipes: pistons, Create contraptions, Sable / Create Aeronautics ships. A moved pipe keeps its cover: it is
    // lifted before the pipe leaves, put back once it lands, and dropped as items if the pipe never lands.
    // -----------------------------------------------------------------------------------------------------------------

    /** Takes a cover off a spot a pipe is about to be moved from, without dropping it. Null when it has none. */
    public static @Nullable FacadeCover takeForMove(Level level, BlockPos pos) {
        var store = store(level);
        var cover = store == null ? null : store.get(pos);

        if (cover == null) {
            return null;
        }

        if (level instanceof ServerLevel serverLevel) {
            // Nothing beside it is touched here, stair facades included: this runs in the middle of a piston push or
            // contraption assembly, where changing other blocks is not safe. A stair left bent towards the gap
            // straightens at its next block update.
            remove(serverLevel, pos);
        } else {
            store.remove(pos.asLong());
        }

        return cover;
    }

    /** Puts a carried cover on the spot its pipe has landed on; drops its items if no coverable pipe is there. */
    public static void placeAfterMove(Level level, BlockPos pos, FacadeCover cover) {
        if (cover.isUnreadFacade()) {
            // Nothing to draw or drop: it goes back on file at its new spot, as a cover loaded from the level would.
            if (level instanceof ServerLevel serverLevel) {
                var saved = serverLevel.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
                var entry = new CompoundTag();
                entry.putLong("Pos", pos.asLong());
                cover.save(entry, serverLevel.registryAccess());
                saved.unread.add(entry);
                saved.setDirty();
            }

            return;
        }

        if (!isCoverable(level.getBlockState(pos).getBlock())) {
            if (!level.isClientSide) {
                drop(level, pos, cover);
            }

            return;
        }

        if (level instanceof ServerLevel serverLevel) {
            put(serverLevel, pos, cover);

            // A stair cover set down somewhere new bends to the stairs there. Only the cover itself changes: the
            // blocks around it are left alone, as a piston or contraption may still be setting its blocks down.
            if (FacadeStairs.isStairs(cover.getFacade())) {
                FacadeStairs.refresh(level, pos);
            }

            return;
        }

        // The client moves pistons too; it lands the cover itself so it never blinks off before the server says so.
        var store = store(level);

        if (store != null) {
            store.put(pos.asLong(), cover);
        }
    }

    /**
     * Puts a cover into a stand-in level that only exists to draw or collide a moving structure (a Create contraption's
     * render or collision world). Nothing is saved or sent.
     */
    public static void putVirtual(Level level, BlockPos pos, FacadeCover cover) {
        if (!cover.isPresent()) {
            return;
        }

        var store = store(level);

        if (store != null) {
            store.put(pos.asLong(), cover);
        }
    }

    /** The same cover with its facade turned by a mover (Create and Sable turn what they carry). */
    public static FacadeCover turned(FacadeCover cover, BlockState facade) {
        if (!(facade.getBlock() instanceof FacadeBlock) || facade == cover.getFacade()) {
            return cover;
        }

        var next = new FacadeCover();
        next.set(facade, cover.facadeItem(), cover.getDisguise(), cover.disguiseItem());
        return next;
    }

    /** Writes carried covers by position (local to whatever carries them). */
    public static ListTag saveCarried(Map<BlockPos, FacadeCover> carried, HolderLookup.Provider registries) {
        var list = new ListTag();

        carried.forEach((pos, cover) -> {
            var entry = new CompoundTag();
            entry.putLong("Pos", pos.asLong());
            cover.save(entry, registries);
            list.add(entry);
        });

        return list;
    }

    /** Reads carried covers back. */
    public static void loadCarried(ListTag list, HolderLookup.Provider registries, Map<BlockPos, FacadeCover> into) {
        into.clear();

        for (var element : list) {
            var entry = (CompoundTag) element;
            var cover = new FacadeCover();
            cover.load(entry, registries);

            // A cover whose facade mod is gone rides along as saved, and is filed back when it lands.
            if (cover.isPresent() || cover.isUnreadFacade()) {
                into.put(BlockPos.of(entry.getLong("Pos")), cover);
            }
        }
    }

    /**
     * Client: the cover of the piston-moved pipe being drawn right now. Vanilla draws a moving block at a spot where
     * nothing is stored (the pipe is in flight), so the piston renderer sets this for the length of its draw.
     */
    private static final ThreadLocal<@Nullable FacadeCover> DRAWING_MOVED = new ThreadLocal<>();

    public static void setDrawingMoved(@Nullable FacadeCover cover) {
        if (cover == null) {
            DRAWING_MOVED.remove();
        } else {
            DRAWING_MOVED.set(cover);
        }
    }

    public static @Nullable FacadeCover drawingMoved() {
        return DRAWING_MOVED.get();
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Client side
    // -----------------------------------------------------------------------------------------------------------------

    /** Client: covers arrived or went (the caller re-draws them). */
    public static void receive(Level clientLevel, List<S2CExternalFacadeCoversPayload.Entry> entries) {
        var store = store(clientLevel);

        if (store == null) {
            return;
        }

        for (var entry : entries) {
            var cover = entry.toCover();

            if (cover == null) {
                store.remove(entry.pos());
            } else {
                store.put(entry.pos(), cover);
            }
        }
    }

    /** Client: a chunk was unloaded; forget its covers (they come back with the chunk). */
    public static void forgetChunk(Level clientLevel, ChunkPos chunk) {
        var store = ((ExternalFacadeCoverLevel) clientLevel).blib$getExternalFacadeCovers();

        if (store != null) {
            store.clearChunk(chunk.toLong());
        }
    }
}
