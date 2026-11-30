package com.blib.api.common.dismemberment.v1.hitbox;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Nov 28 - limb hitboxes you can walk into and stand on. AzureLib 3.2.10's "solid and platform colliders for bone
 * hitboxes", built on BLib's own limb hitboxes instead of Azure's.
 * <h2>How a mob gets them</h2>
 * <ol>
 * <li>Add the mob to the entity type tag {@code blib:hitbox_colliders}
 * ({@code data/blib/tags/entity_type/hitbox_colliders.json}). Nothing is checked for a mob that is not in it, so every
 * mob that exists today behaves exactly as before.</li>
 * <li>Give a limb the tag {@code "solid"} or {@code "platform"} - in the mob's {@code blib_hitboxes} data file
 * ({@code "tags": ["platform"]}) or in the limb rule in code.</li>
 * </ol>
 * <ul>
 * <li><b>solid</b> - blocks movement from every side, like a block.</li>
 * <li><b>platform</b> - can be stood on and stepped up onto, but is walked through from the side and from below.</li>
 * </ul>
 * Whoever stands on either kind is carried along when the limb moves, and turned with it when it turns.
 * <h2>Where it runs</h2> Mobs are moved by the server, a player by that player's own game - so each side collides the
 * things it moves, as the game does for blocks. The hitbox data files are sent to players
 * ({@code S2CLimbHitboxSettingsSyncPayload}) so both sides agree on which limbs are solid.
 * <h2>Cost</h2> Until a tagged mob has actually been seen with a solid or platform limb, every hook here is one boolean
 * read. After that, a moving entity looks for tagged mobs within reach of its move, and a tagged mob's boxes are worked
 * out once a tick and shared by everyone who asks.
 */
public final class LimbHitboxColliders {

    /** Limb tag: blocks movement from every side. */
    public static final String SOLID_TAG = "solid";

    /** Limb tag: can be stood on; passed through from the side and from below. */
    public static final String PLATFORM_TAG = "platform";

    /** Only mobs in this tag are ever checked for solid or platform limbs. */
    public static final TagKey<EntityType<?>> COLLIDER_ENTITIES = TagKey.create(
        Registries.ENTITY_TYPE,
        ResourceLocation.fromNamespaceAndPath("blib", "hitbox_colliders")
    );

    /** How far below a platform's top a mover's feet may be and still count as "on top of it" (a half-block step). */
    public static final double PLATFORM_STEP = 0.5D;

    private static final double STAND_EPSILON = 0.05D;

    /** A limb that jumps further than this in one tick teleported (or changed pose outright); nobody is carried. */
    private static final double MAX_CARRY = 4.0D;

    private static final double MAX_TURN = 90.0D;

    /** A limb can stand this far outside its mob's own bounding box; the search for tagged mobs reaches that far. */
    private static final double SEARCH_REACH = 8.0D;

    private static final Box[] NO_BOXES = new Box[0];

    private static volatile boolean present;

    /** One solid or platform limb box, where it is this tick. */
    private record Box(
        AABB bounds,
        boolean platform,
        double centerX,
        double centerZ,
        double heading
    ) {}

    private record Frame(
        long gameTime,
        Box[] boxes
    ) {}

    /** Where each box was last tick, to carry riders by the difference. */
    private static final class History {

        long gameTime = Long.MIN_VALUE;

        double[] values = new double[0];
    }

    // One of each per side: an entity equals its other-side copy (equality is by network id), and in singleplayer both
    // copies live in this one game.
    private static final Map<Entity, Frame> SERVER_FRAMES = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<Entity, Frame> CLIENT_FRAMES = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<Entity, History> SERVER_HISTORY = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<Entity, History> CLIENT_HISTORY = Collections.synchronizedMap(new WeakHashMap<>());

    private LimbHitboxColliders() {}

    /** True once any tagged mob with a solid or platform limb has been seen. Every hook returns at once until then. */
    public static boolean present() {
        return present;
    }

    /** Called when the server stops, so the next world starts with the hooks idle again. */
    public static void reset() {
        present = false;
        SERVER_FRAMES.clear();
        SERVER_HISTORY.clear();
    }

    /** True for a living mob in the {@code blib:hitbox_colliders} tag. */
    public static boolean isColliderEntity(Entity entity) {
        return entity instanceof LivingEntity && entity.isAlive() && entity.getType().is(COLLIDER_ENTITIES);
    }

    private static Box[] boxes(Entity owner) {
        if (!(owner instanceof LivingEntity living)) {
            return NO_BOXES;
        }

        var frames = owner.level().isClientSide ? CLIENT_FRAMES : SERVER_FRAMES;
        var gameTime = owner.level().getGameTime();
        var frame = frames.get(owner);

        if (frame != null && frame.gameTime() == gameTime) {
            return frame.boxes();
        }

        List<Box> found = null;

        for (var volume : LimbHitboxRegistry.getHitboxes(living)) {
            var platform = volume.hasTag(PLATFORM_TAG);

            if (!platform && !volume.hasTag(SOLID_TAG)) {
                continue;
            }

            if (found == null) {
                found = new ArrayList<>();
            }

            found.add(box(volume, platform));
        }

        var boxes = found == null ? NO_BOXES : found.toArray(NO_BOXES);
        frames.put(owner, new Frame(gameTime, boxes));

        if (boxes.length > 0) {
            present = true;
        }

        return boxes;
    }

    /** The upright box around a turned limb box - collision in the game is always against upright boxes. */
    private static Box box(LimbHitboxVolume volume, boolean platform) {
        var c = volume.center();
        var h = volume.halfExtents();
        var x = volume.xAxis();
        var y = volume.yAxis();
        var z = volume.zAxis();
        var ex = Math.abs(x.x) * h.x + Math.abs(y.x) * h.y + Math.abs(z.x) * h.z;
        var ey = Math.abs(x.y) * h.x + Math.abs(y.y) * h.y + Math.abs(z.y) * h.z;
        var ez = Math.abs(x.z) * h.x + Math.abs(y.z) * h.y + Math.abs(z.z) * h.z;
        var flat = x.x * x.x + x.z * x.z;
        var heading = flat < 1.0E-8D ? Double.NaN : Math.atan2(x.z, x.x);
        return new Box(new AABB(c.x - ex, c.y - ey, c.z - ez, c.x + ex, c.y + ey, c.z + ez), platform, c.x, c.z, heading);
    }

    private static boolean accepts(Box box, AABB moverBox) {
        return !box.platform() || moverBox.minY >= box.bounds().maxY - PLATFORM_STEP;
    }

    @FunctionalInterface
    private interface Visitor {

        /** Return true to stop looking. */
        boolean visit(Box box);
    }

    private static void forEachCollider(Entity mover, AABB area, Visitor visitor) {
        var owners = mover.level().getEntities(mover, area.inflate(SEARCH_REACH), LimbHitboxColliders::isColliderEntity);

        for (var owner : owners) {
            if (owner == mover || mover.isPassengerOfSameVehicle(owner)) {
                continue;
            }

            for (var box : boxes(owner)) {
                if (box.bounds().intersects(area) && visitor.visit(box)) {
                    return;
                }
            }
        }
    }

    /** Does this side move this entity, and does it collide at all? */
    private static boolean collides(Entity mover) {
        if (!present || mover.noPhysics || mover.isSpectator()) {
            return false;
        }

        // A player is moved by that player's own game; the server takes its word, as it does for blocks.
        return mover.level().isClientSide() || !(mover instanceof Player);
    }

    /** Adds the solid and platform limbs in the way of a move to what the mover collides with. */
    public static List<VoxelShape> appendColliders(Entity mover, AABB area, List<VoxelShape> shapes) {
        if (!collides(mover)) {
            return shapes;
        }

        var moverBox = mover.getBoundingBox();
        var extra = new ArrayList<VoxelShape>();

        forEachCollider(mover, area, box -> {
            if (accepts(box, moverBox)) {
                extra.add(Shapes.create(box.bounds()));
            }

            return false;
        });

        if (extra.isEmpty()) {
            return shapes;
        }

        var result = new ArrayList<VoxelShape>(shapes.size() + extra.size());
        result.addAll(shapes);
        result.addAll(extra);
        return result;
    }

    /**
     * After a move was worked out: if it would leave the mover sunk into the top of a limb it may stand on (the limb
     * rose under it, or it walked onto a slightly higher one), lifts it onto that top instead - a step up of at most
     * {@link #PLATFORM_STEP}.
     */
    public static Vec3 resolveStanding(Entity mover, Vec3 movement, Vec3 result) {
        if (!collides(mover) || movement.y > 0 || result.y > 0) {
            return result;
        }

        var box = mover.getBoundingBox();
        var moved = box.move(result.x, result.y, result.z);
        var area = new AABB(moved.minX, Math.min(moved.minY, box.minY), moved.minZ, moved.maxX, box.minY + PLATFORM_STEP, moved.maxZ);
        var best = new double[] { Double.NEGATIVE_INFINITY };

        forEachCollider(mover, area, collider -> {
            var top = collider.bounds().maxY;

            if (
                top > moved.minY && top <= box.minY + PLATFORM_STEP && accepts(collider, box)
                    && overlapsHorizontally(moved, collider.bounds()) && top > best[0]
            ) {
                best[0] = top;
            }

            return false;
        });

        if (best[0] == Double.NEGATIVE_INFINITY) {
            return result;
        }

        var lift = best[0] - box.minY;

        if (!mover.level().noCollision(mover, box.move(result.x, lift, result.z))) {
            return result;
        }

        return new Vec3(result.x, lift, result.z);
    }

    /** For sneaking: a limb under the edge counts as ground, so a sneaking player does not walk off onto... a limb. */
    public static boolean blocksFall(Entity entity, AABB area) {
        if (!present || entity.noPhysics || entity.isSpectator()) {
            return false;
        }

        var moverBox = entity.getBoundingBox();
        var found = new boolean[1];

        forEachCollider(entity, area, box -> {
            if (accepts(box, moverBox)) {
                found[0] = true;
                return true;
            }

            return false;
        });

        return found[0];
    }

    /** For the server's "flying is not enabled" check: a player standing on a limb is standing on something. */
    public static boolean isSupported(Entity entity) {
        if (!present) {
            return false;
        }

        var area = entity.getBoundingBox().inflate(0.0625D).expandTowards(0, -0.55D, 0);
        var found = new boolean[1];

        forEachCollider(entity, area, box -> {
            found[0] = true;
            return true;
        });

        return found[0];
    }

    /** Once a tick for every entity: a tagged mob carries whoever stands on its limbs by how far each limb moved. */
    public static void tickPlatform(Entity platform) {
        if (!(platform instanceof LivingEntity) || !platform.getType().is(COLLIDER_ENTITIES)) {
            return;
        }

        var histories = platform.level().isClientSide ? CLIENT_HISTORY : SERVER_HISTORY;

        if (!platform.isAlive()) {
            histories.remove(platform);
            return;
        }

        var boxes = boxes(platform);

        if (boxes.length == 0) {
            histories.remove(platform);
            return;
        }

        var history = histories.computeIfAbsent(platform, ignored -> new History());
        var gameTime = platform.level().getGameTime();
        // Only carry across two ticks in a row with the same limbs; anything else (a lost limb, a pause) starts afresh.
        var continuous = history.gameTime == gameTime - 1 && history.values.length == boxes.length * 4;

        if (history.values.length != boxes.length * 4) {
            history.values = new double[boxes.length * 4];
        }

        var values = history.values;

        for (int i = 0; i < boxes.length; i++) {
            var box = boxes[i];
            var top = box.bounds().maxY;
            var o = i * 4;

            if (continuous) {
                var dx = box.centerX() - values[o];
                var dy = top - values[o + 1];
                var dz = box.centerZ() - values[o + 2];
                var before = values[o + 3];
                var turn = Double.isNaN(box.heading()) || Double.isNaN(before)
                    ? 0.0D
                    : Mth.wrapDegrees(Math.toDegrees(box.heading() - before));

                if (
                    (dx != 0 || dy != 0 || dz != 0 || turn != 0) && Math.abs(dx) < MAX_CARRY && Math.abs(dy) < MAX_CARRY
                        && Math.abs(dz) < MAX_CARRY && Math.abs(turn) < MAX_TURN
                ) {
                    carryRiders(platform, box, dx, dy, dz, turn);
                }
            }

            values[o] = box.centerX();
            values[o + 1] = top;
            values[o + 2] = box.centerZ();
            values[o + 3] = box.heading();
        }

        history.gameTime = gameTime;
    }

    private static void carryRiders(Entity platform, Box box, double dx, double dy, double dz, double turn) {
        var bounds = box.bounds();
        var top = bounds.maxY;
        var previousTop = top - dy;
        var low = Math.min(top, previousTop) - PLATFORM_STEP;
        var high = Math.max(top, previousTop) + STAND_EPSILON;
        var area = new AABB(bounds.minX, low, bounds.minZ, bounds.maxX, high, bounds.maxZ);
        var riders = platform.level().getEntities(platform, area, entity -> {
            if (!isCarriable(entity, platform)) {
                return false;
            }

            var feet = entity.getBoundingBox().minY;
            return feet >= low && feet <= high && overlapsHorizontally(entity.getBoundingBox(), bounds);
        });

        var radians = Math.toRadians(turn);
        var cos = Math.cos(radians);
        var sin = Math.sin(radians);
        var previousX = box.centerX() - dx;
        var previousZ = box.centerZ() - dz;

        for (var rider : riders) {
            var moveX = dx;
            var moveZ = dz;

            if (turn != 0) {
                var offsetX = rider.getX() - previousX;
                var offsetZ = rider.getZ() - previousZ;
                moveX += offsetX * cos - offsetZ * sin - offsetX;
                moveZ += offsetX * sin + offsetZ * cos - offsetZ;

                var yaw = (float) turn;
                rider.setYRot(rider.getYRot() + yaw);
                rider.setYHeadRot(rider.getYHeadRot() + yaw);

                if (rider instanceof LivingEntity living) {
                    living.setYBodyRot(living.yBodyRot + yaw);
                }
            }

            rider.move(MoverType.SHULKER_BOX, new Vec3(moveX, dy, moveZ));
            rider.setOnGround(true);
            rider.resetFallDistance();

            var velocity = rider.getDeltaMovement();

            if (velocity.y < 0) {
                rider.setDeltaMovement(velocity.x, 0, velocity.z);
            }
        }
    }

    private static boolean isCarriable(Entity entity, Entity platform) {
        return entity != platform && entity.onGround() && !entity.isPassenger() && !entity.noPhysics && !entity.isSpectator()
            && !entity.isPassengerOfSameVehicle(platform) && simulatesMovement(entity);
    }

    /** Each side carries only what it moves: the server its mobs, a player's game that player. */
    private static boolean simulatesMovement(Entity entity) {
        if (entity.level().isClientSide()) {
            return entity instanceof Player player ? player.isLocalPlayer() : entity.isControlledByLocalInstance();
        }

        return !(entity instanceof Player) && entity.isControlledByLocalInstance();
    }

    private static boolean overlapsHorizontally(AABB a, AABB b) {
        return a.minX < b.maxX && a.maxX > b.minX && a.minZ < b.maxZ && a.maxZ > b.minZ;
    }
}
