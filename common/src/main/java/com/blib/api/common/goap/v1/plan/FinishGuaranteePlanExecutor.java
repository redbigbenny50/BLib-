package com.blib.api.common.goap.v1.plan;

import com.just.ai.goap.Agent;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.plan.Plan;
import com.just.ai.goap.plan.executor.PlanExecutor;
import com.just.ai.goap.plan.executor.impl.ConcurrentPlanExecutor;
import com.just.ai.goap.state.ReadableWorldState;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.util.List;

import com.blib.internal.common.goap.BLibGoapErrors;
import com.blib.mod.common.registry.init.BLibGameRules;

/**
 * Wraps a {@link ConcurrentPlanExecutor} so every started action also gets {@code onFinish}, which just-goap 0.4.1
 * skips when a plan aborts, is displaced (wandering replaced via {@link ActionMaskPlanResolver}) or is abandoned. A
 * started action has {@code getActionTick() > 0}. Cleanup runs after the plan leaves the active list, each call caught
 * on its own. {@code /gamerule blibGoapFinishGuarantee false} makes it a pass-through.
 */
public final class FinishGuaranteePlanExecutor<T extends LivingEntity> implements PlanExecutor<T> {

    /** ConcurrentPlanExecutor caps BLib agents at 5 concurrent plans; generous headroom for any future raise. */
    private static final int MAX_TRACKED_PLANS = 16;

    private final T actor;

    private final ConcurrentPlanExecutor<T> delegate;

    @SuppressWarnings("unchecked")
    private final Plan<T>[] snapshotPlans = (Plan<T>[]) new Plan<?>[MAX_TRACKED_PLANS];

    private final int[] snapshotActionIndex = new int[MAX_TRACKED_PLANS];

    private final int[] snapshotActionTick = new int[MAX_TRACKED_PLANS];

    private int snapshotCount;

    private @Nullable Agent<T> agent;

    public FinishGuaranteePlanExecutor(T actor, ConcurrentPlanExecutor<T> delegate) {
        this.actor = actor;
        this.delegate = delegate;
    }

    /**
     * The wrapped executor, for code that needs the concrete type (the GOAP debug view reads its active plans).
     *
     * @return the ConcurrentPlanExecutor behind {@code executor}, or null if it is neither one nor a wrapper of one
     */
    @SuppressWarnings("unchecked")
    public static <T> @Nullable ConcurrentPlanExecutor<T> unwrapConcurrent(PlanExecutor<T> executor) {
        if (executor instanceof FinishGuaranteePlanExecutor<?> wrapper) {
            return (ConcurrentPlanExecutor<T>) wrapper.delegate;
        }

        return executor instanceof ConcurrentPlanExecutor<T> concurrent ? concurrent : null;
    }

    public ConcurrentPlanExecutor<T> getDelegate() {
        return delegate;
    }

    @Override
    public Result execute(ExecutionContext<T> context) {
        agent = context.agent();

        if (!isEnabled()) {
            return delegate.execute(context);
        }

        takeSnapshot();

        var result = delegate.execute(context);

        for (var i = 0; i < snapshotCount; i++) {
            var plan = snapshotPlans[i];

            // Gone, still on the same action, and its tick moved by exactly one: perform ran and returned ABORT.
            // FINISHED moves the index; INVALID leaves the tick where it was - both already called onFinish.
            if (
                !isActive(plan)
                    && plan.getCurrentActionIndex() == snapshotActionIndex[i]
                    && plan.getActionTick() == snapshotActionTick[i] + 1
            ) {
                finishCurrentAction(plan, context.currentWorldState(), context.previousWorldState(), "onFinish (aborted)");
            }
        }

        clearSnapshot();

        return result;
    }

    @Override
    public void supplyPlans(SupplyContext<T> context) {
        agent = context.agent();

        if (!isEnabled()) {
            delegate.supplyPlans(context);
            return;
        }

        takeSnapshot();
        delegate.supplyPlans(context);
        finishVanishedStartedPlans(context.worldState(), "onFinish (displaced)");
        clearSnapshot();
    }

    @Override
    public void supplyPlans(List<Plan<T>> plans, T actor, ReadableWorldState worldState) {
        if (!isEnabled()) {
            delegate.supplyPlans(plans, actor, worldState);
            return;
        }

        takeSnapshot();
        delegate.supplyPlans(plans, actor, worldState);
        finishVanishedStartedPlans(worldState, "onFinish (displaced)");
        clearSnapshot();
    }

    @Override
    public boolean hasActivePlans() {
        return delegate.hasActivePlans();
    }

    @Override
    public void abandonAllPlans() {
        if (!isEnabled() || !delegate.hasActivePlans()) {
            delegate.abandonAllPlans();
            return;
        }

        takeSnapshot();
        delegate.abandonAllPlans();

        var worldState = agent == null ? null : agent.getCurrentWorldState();
        finishVanishedStartedPlans(worldState, "onFinish (abandoned)");
        clearSnapshot();
    }

    private boolean isEnabled() {
        return actor.level().getGameRules().getBoolean(BLibGameRules.GOAP_FINISH_GUARANTEE);
    }

    private void takeSnapshot() {
        var activePlans = delegate.getActivePlans();
        var count = Math.min(activePlans.size(), MAX_TRACKED_PLANS);

        for (var i = 0; i < count; i++) {
            var plan = activePlans.get(i);
            snapshotPlans[i] = plan;
            snapshotActionIndex[i] = plan.getCurrentActionIndex();
            snapshotActionTick[i] = plan.getActionTick();
        }

        snapshotCount = count;
    }

    private void clearSnapshot() {
        for (var i = 0; i < snapshotCount; i++) {
            snapshotPlans[i] = null;
        }

        snapshotCount = 0;
    }

    private boolean isActive(Plan<T> plan) {
        var activePlans = delegate.getActivePlans();

        for (var i = 0; i < activePlans.size(); i++) {
            if (activePlans.get(i) == plan) {
                return true;
            }
        }

        return false;
    }

    private void finishVanishedStartedPlans(@Nullable ReadableWorldState worldState, String where) {
        for (var i = 0; i < snapshotCount; i++) {
            var plan = snapshotPlans[i];

            if (plan.getActionTick() > 0 && !isActive(plan)) {
                finishCurrentAction(plan, worldState, worldState, where);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void finishCurrentAction(
        Plan<T> plan,
        @Nullable ReadableWorldState worldState,
        @Nullable ReadableWorldState previousWorldState,
        String where
    ) {
        var actions = plan.getActions();
        var index = plan.getCurrentActionIndex();

        if (index < 0 || index >= actions.size()) {
            return;
        }

        var action = (Action<T>) (Action<?>) actions.get(index);

        try {
            var context = new Action.Context<T>();
            context.set(action, actor, agent, plan.getActionBlackboard(), plan, worldState, previousWorldState);
            action.onFinish(context);
        } catch (RuntimeException | LinkageError | StackOverflowError error) {
            BLibGoapErrors.report(where + " of " + action.getName(), actor, error);
        }
    }
}
