package com.blib.api.common.goap.v1;

import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import com.just.ai.goap.plan.ReplanPolicies;
import com.just.ai.goap.plan.executor.impl.ConcurrentPlanExecutor;
import net.minecraft.world.entity.LivingEntity;

import java.util.function.UnaryOperator;

import com.blib.api.common.goap.v1.plan.ActionMaskPlanResolver;
import com.blib.api.common.goap.v1.plan.FinishGuaranteePlanExecutor;
import com.blib.internal.common.goap.BLibGoapErrors;
import com.blib.mod.common.registry.init.BLibGameRules;

public class LivingEntityAgent<T extends LivingEntity> {

    /**
     * How long an agent rests after its update threw, in ticks.
     * <p>
     * A failure is almost always deterministic - the same sensor throws on the same input every tick - so retrying at
     * once just pays for another exception and stack trace each tick. One second lets the world move on (a target dies,
     * a block changes) before trying again, while still recovering on its own if the cause was transient.
     * </p>
     */
    private static final int ERROR_REST_TICKS = 20;

    private final Agent<T> agent;

    private boolean isEnabled;

    /** The actor's tickCount before which update does nothing, after an isolated failure. */
    private int restUntilTick = Integer.MIN_VALUE;

    /** Set once a dying actor's plans have been finished, so it is done exactly once. */
    private boolean finishedOnDeath;

    public LivingEntityAgent(
        T actor,
        UnaryOperator<Agent.Builder<T>> builderUnaryOperator
    ) {
        // The executor is wrapped so every action that started also finishes. See FinishGuaranteePlanExecutor for the
        // three paths just-goap skips onFinish on. It passes straight through while blibGoapFinishGuarantee is false.
        this.agent = Agent.builder(actor)
            .withPlanExecutor(
                new FinishGuaranteePlanExecutor<>(
                    actor,
                    ConcurrentPlanExecutor.<T>builder()
                        .withPlanResolver(new ActionMaskPlanResolver<>())
                        .withMaxConcurrentPlans(5)
                        .build()
                )
            )
            .withReplanPolicy(ReplanPolicies.ifNoActivePlans())
            .apply(builderUnaryOperator)
            .build();
        this.isEnabled = true;
    }

    public void update(Graph<T> graph) {
        var actor = agent.getActor();

        if (!isEnabled) {
            return;
        }

        if (actor.isDeadOrDying()) {
            finishPlansOnDeath(actor);
            return;
        }

        if (actor.tickCount < restUntilTick) {
            return;
        }

        var gameRules = actor.level().getGameRules();

        // Read every tick so /gamerule blibGoapSensingOptimizations takes effect at once; one rule lookup is nothing
        // next to the update. This is the only BLib call into just-goap 0.4.1 API: remove it (and the BLibGameRules
        // import) if just_goap_version ever goes back to 0.4.0, or common will not compile.
        agent.setSensingOptimizationsEnabled(gameRules.getBoolean(BLibGameRules.GOAP_SENSING_OPTIMIZATIONS));

        // Errors from sensors, the planner or actions are logged once per cause and the agent rests instead of
        // crashing the server (blibGoapErrorIsolation false rethrows). StackOverflowError is caught; other VM
        // errors are not.
        // Times this graph's sensors while a /blib perf session runs (no-op otherwise).
        com.blib.internal.common.perf.TimedSensors.ensureWrapped(graph);

        try {
            agent.update(graph);
        } catch (RuntimeException | LinkageError | AssertionError | StackOverflowError error) {
            if (!gameRules.getBoolean(BLibGameRules.GOAP_ERROR_ISOLATION)) {
                throw error;
            }

            BLibGoapErrors.report("agent update", actor, error);
            restUntilTick = actor.tickCount + ERROR_REST_TICKS;

            try {
                agent.abandonPlan();
            } catch (RuntimeException | LinkageError | StackOverflowError abandonError) {
                BLibGoapErrors.report("abandon after failure", actor, abandonError);
            }
        }
    }

    /**
     * A dying actor stops updating, so its running plans would never finish and any cleanup in their onFinish (a
     * reservation, a claimed egg, a carried flag) would be lost. With the finish guarantee on, the plans are abandoned
     * once, which runs onFinish for every action that had started.
     */
    private void finishPlansOnDeath(T actor) {
        if (finishedOnDeath || actor.level().isClientSide()) {
            return;
        }

        finishedOnDeath = true;

        if (!agent.hasPlan() || !actor.level().getGameRules().getBoolean(BLibGameRules.GOAP_FINISH_GUARANTEE)) {
            return;
        }

        try {
            agent.abandonPlan();
        } catch (RuntimeException | LinkageError | StackOverflowError error) {
            BLibGoapErrors.report("abandon on death", actor, error);
        }
    }

    /**
     * As on death, for an actor leaving the level another way: discarded or changed dimension. It stops updating just
     * the same, so without this the onFinish cleanup of its running actions never ran. Not called on a chunk unload
     * (see BLib's entity remove listener): an unloaded mob is saved and replans when it loads.
     */
    public void finishPlansOnLeave() {
        finishPlansOnDeath(agent.getActor());
    }

    /**
     * Whether this agent has a plan running. Only a planless agent is safe to throttle: update also drives execution
     * (walking, digging, doors), while a planless update only senses and plans.
     */
    public boolean hasPlan() {
        return agent.hasPlan();
    }

    public void setEnabled(boolean isEnabled) {
        this.isEnabled = isEnabled;
    }

    public Agent<T> getBackingAgent() {
        return agent;
    }
}
