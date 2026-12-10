package com.blib.internal.mixin;

import com.just.ai.goap.graph.Graph;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.api.common.goap.v1.GOAPUser;
import com.blib.api.common.goap.v1.LivingEntityAgent;
import com.blib.internal.common.perf.BLibPerfProfiler;

@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_GOAPUser extends Entity implements GOAPUser<LivingEntity>, com.blib.internal.common.goap.GoapAgentHolder {

    @Unique
    private LivingEntityAgent<LivingEntity> blib$goapAgent;

    public MixinLivingEntity_GOAPUser(EntityType<?> entityType, Level level) {
        super(entityType, level);
    }

    /**
     * Builds the agent the first time it is needed, and only on the server for an entity that has a graph. Players,
     * vanilla mobs, armor stands and every client-side copy never use one, so they no longer each allocate a full
     * just-goap agent when they load.
     */
    @Override
    public void blib$finishPlansOnLeave() {
        if (blib$goapAgent != null) {
            blib$goapAgent.finishPlansOnLeave();
        }
    }

    @Unique
    private @Nullable LivingEntityAgent<LivingEntity> blib$agentIfNeeded() {
        if (blib$goapAgent == null && !level().isClientSide && blib$getGOAPGraphOrNull() != null) {
            var self = LivingEntity.class.cast(this);
            blib$goapAgent = new LivingEntityAgent<>(self, this::blib$applyGOAPAgentProperties);
        }

        return blib$goapAgent;
    }

    /**
     * How often an idle agent (no plan, no target) re-senses and re-plans, in ticks. Agent.update is the largest AI
     * cost per mob, and its phases (sensing, planning, execution) are private inside just-goap, so it can only be
     * throttled as a whole.
     */
    @Unique
    private static final int blib$IDLE_GOAP_INTERVAL_TICKS = 4;

    /**
     * Combat is never throttled: an agent with a target updates every tick, so reaction time in a fight is unchanged.
     */
    @Unique
    private boolean blib$isGoapCombatActive() {
        return LivingEntity.class.cast(this) instanceof Mob mob && mob.getTarget() != null;
    }

    @Inject(at = @At("HEAD"), method = "tick")
    public void tick(CallbackInfo callbackInfo) {
        if (level().isClientSide) {
            return;
        }

        // Respect NoAI like vanilla's Mob.serverAiStep does; this runs from LivingEntity.tick, which doesn't check it.
        // Commands and capture tools rely on setNoAi(true) to freeze a mob.
        if ((Object) this instanceof Mob mob && mob.isNoAi()) {
            return;
        }

        var graph = blib$getGOAPGraphOrNull();

        // A mob can return a null graph to skip its agent entirely (e.g. an egg that doesn't want to hatch).
        if (graph == null || blib$agentIfNeeded() == null) {
            return;
        }

        // Throttle only an agent with no plan and no target. Execution drives the navigator, block breaking and doors,
        // so skipping updates on a working agent slows it down; an agent with no plan executes nothing, so running it
        // every 4 ticks instead of every tick is invisible. Staggered by entity id so agents don't all plan on the same
        // tick.
        if (
            !blib$goapAgent.hasPlan()
                && !blib$isGoapCombatActive()
                && (tickCount + getId()) % blib$IDLE_GOAP_INTERVAL_TICKS != 0
        ) {
            return;
        }

        // /blib perf: one static boolean read when no session runs.
        if (BLibPerfProfiler.isActive()) {
            var startNanos = System.nanoTime();
            blib$goapAgent.update(graph);
            BLibPerfProfiler.recordAi(this, System.nanoTime() - startNanos);
            return;
        }

        blib$goapAgent.update(graph);
    }

    /**
     * Also builds the agent for a GOAP mob whose graph is null right now (a captured or cocooned state, say), so a call
     * that disables it - a net, shackles, an incapacitated host - is not lost: an agent built later would start
     * enabled. Entities with no graph of their own (players, vanilla mobs) still get none.
     */
    @Override
    public @Nullable LivingEntityAgent<LivingEntity> blib$getGOAPAgentOrNull() {
        if (
            blib$goapAgent == null
                && !level().isClientSide
                && com.blib.internal.common.goap.GoapUsers.usesGoap(LivingEntity.class.cast(this))
        ) {
            var self = LivingEntity.class.cast(this);
            blib$goapAgent = new LivingEntityAgent<>(self, this::blib$applyGOAPAgentProperties);
        }

        return blib$agentIfNeeded();
    }

    @Override
    public Graph<LivingEntity> blib$getGOAPGraphOrNull() {
        return null;
    }
}
