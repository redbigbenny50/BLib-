package com.blib.mod.common.gameplay.goap;

import com.just.ai.goap.Agent;
import com.just.ai.goap.debug.AgentDiagnosticsSnapshot;
import com.just.ai.goap.debug.PlanSearchResult;
import com.just.ai.goap.graph.Graph;
import com.just.ai.goap.plan.Plan;
import com.just.ai.goap.state.ReadableWorldState;
import com.just.ai.goap.state.SensingWorldState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import com.blib.api.common.goap.v1.GOAPUser;
import com.blib.api.common.goap.v1.plan.FinishGuaranteePlanExecutor;
import com.blib.mod.BLib;
import com.blib.mod.client.render.goap.model.GOAPAgentDebugData;
import com.blib.mod.client.render.goap.model.GOAPDiagnosticsDebugData;
import com.blib.mod.client.render.goap.model.GOAPGraphDebugData;
import com.blib.mod.client.render.goap.model.GOAPPlanDebugData;
import com.blib.mod.client.render.goap.model.GOAPPlanSearchResultData;
import com.blib.mod.common.network.packet.S2CGOAPDebugPayload;

@ApiStatus.Internal
final class GOAPDebugPayloadBuilder {

    private static final int MAX_LABEL_LENGTH = 80;

    private static final int MAX_DETAIL_LENGTH = 180;

    private GOAPDebugPayloadBuilder() {
        throw new UnsupportedOperationException();
    }

    @SuppressWarnings("unchecked")
    static void buildAndSend(MinecraftServer server, ServerPlayer player, GOAPDebugTrackingState state) {
        var resolved = new ArrayList<LivingEntity>();

        for (var entityUuid : state.entityUuids()) {
            var entity = resolveEntity(server, entityUuid);

            if (!(entity instanceof LivingEntity livingEntity)) {
                continue;
            }

            if (((GOAPUser<LivingEntity>) livingEntity).blib$getGOAPAgentOrNull() != null) {
                resolved.add(livingEntity);
            }
        }

        clampSelection(state, resolved.size());
        var agents = new ArrayList<GOAPAgentDebugData>();

        // Only the selected agent has its sensors run again and carries its last plan searches. The viewer shows the
        // plan, the world state and those searches, so nothing else (graph nodes, blackboards) is built or sent.
        for (var i = 0; i < resolved.size(); i++) {
            var livingEntity = resolved.get(i);
            var goapUser = (GOAPUser<LivingEntity>) livingEntity;
            var agent = goapUser.blib$getGOAPAgentOrNull().getBackingAgent();
            agents.add(buildAgentData(livingEntity, agent, goapUser.blib$getGOAPGraphOrNull(), i == state.selectedIndex()));
        }

        var wsPage = clampWorldStatePage(state, agents);

        var payload = new S2CGOAPDebugPayload(agents, state.selectedIndex(), state.worldStateAutoPage(), wsPage);
        BLib.MOD.networking().sendToClient(player, payload);
    }

    private static GOAPAgentDebugData buildAgentData(
        LivingEntity livingEntity,
        Agent<LivingEntity> agent,
        @Nullable Graph<LivingEntity> graph,
        boolean full
    ) {
        var debugWorldState = full
            ? buildDebugWorldState(livingEntity, graph, agent.getCurrentWorldState())
            : agent.getCurrentWorldState();
        var plans = buildPlanData(agent);
        var graphGoalCount = graph == null ? 0 : graph.getAvailableGoals().size();
        var graphActionCount = graph == null ? 0 : graph.getAvailableActions().size();
        var worldState = debugWorldState == null ? Map.<String, String>of() : snapshotWorldState(debugWorldState);
        var diagnostics = full ? buildDiagnosticsData(agent) : GOAPDiagnosticsDebugData.EMPTY;
        var graphDebug = new GOAPGraphDebugData(List.of(), List.of(), List.of(), diagnostics);
        var pos = livingEntity.blockPosition();

        return new GOAPAgentDebugData(
            livingEntity.getId(),
            livingEntity.getName().getString(),
            livingEntity.getUUID().toString(),
            pos.getX(),
            pos.getY(),
            pos.getZ(),
            agent.getTick(),
            agent.hasPlan(),
            plans,
            graphGoalCount,
            graphActionCount,
            List.of(),
            worldState,
            Map.of(),
            Map.of(),
            graphDebug
        );
    }

    private static GOAPDiagnosticsDebugData buildDiagnosticsData(Agent<LivingEntity> agent) {
        var diagnostics = agent.getDebug().getDiagnostics();
        if (!diagnostics.isEnabled()) {
            return GOAPDiagnosticsDebugData.EMPTY;
        }
        return buildDiagnosticsData(diagnostics.snapshot(agent.getTick()));
    }

    private static GOAPDiagnosticsDebugData buildDiagnosticsData(AgentDiagnosticsSnapshot snapshot) {
        return new GOAPDiagnosticsDebugData(
            snapshot.tick(),
            true,
            snapshot.planSearches()
                .stream()
                .map(GOAPDebugPayloadBuilder::buildPlanSearchData)
                .toList(),
            List.of()
        );
    }

    private static GOAPPlanSearchResultData buildPlanSearchData(PlanSearchResult search) {
        return new GOAPPlanSearchResultData(
            search.tick(),
            truncate(search.goalName()),
            search.goalPreconditionsSatisfied(),
            search.desiredConditionsSatisfied(),
            truncateList(search.rootUnsatisfiedConditions()),
            search.status().name(),
            truncateList(search.selectedActions()),
            search.cost(),
            search.truncated(),
            List.of()
        );
    }

    private static List<String> truncateList(List<String> values) {
        return values.stream().map(GOAPDebugPayloadBuilder::truncateDetail).toList();
    }

    private static List<GOAPPlanDebugData> buildPlanData(Agent<LivingEntity> agent) {
        var executor = agent.getPlanExecutor();
        var plans = new ArrayList<GOAPPlanDebugData>();

        // BLib agents run a FinishGuaranteePlanExecutor wrapped around the concurrent one.
        var concurrent = FinishGuaranteePlanExecutor.unwrapConcurrent(executor);

        if (concurrent != null) {
            for (var plan : concurrent.getActivePlans()) {
                plans.add(buildSinglePlanData(plan));
            }
        }

        return plans;
    }

    /** Blackboards and the remaining cost are not read by the viewer, so they are sent empty (-1 for the cost). */
    private static GOAPPlanDebugData buildSinglePlanData(Plan<LivingEntity> plan) {
        var actionNames = new ArrayList<String>();

        for (var action : plan.getActions()) {
            actionNames.add(action.getName());
        }

        return new GOAPPlanDebugData(
            plan.getGoal().getName(),
            plan.getPlanState().name(),
            plan.getInitialCost(),
            plan.getCurrentActionIndex(),
            actionNames,
            Map.of(),
            Map.of(),
            plan.getTick(),
            plan.getActionTick(),
            -1.0f,
            currentActionName(plan)
        );
    }

    private static void populateSensorValues(
        @Nullable Graph<LivingEntity> graph,
        @Nullable ReadableWorldState worldState
    ) {
        if (graph == null || worldState == null) {
            return;
        }

        var sensorKeys = new ArrayList<>(graph.getSensorMap().keySet());
        sensorKeys.sort(Comparator.comparing(key -> key.id()));

        for (var sensorKey : sensorKeys) {
            try {
                worldState.getOrNull(sensorKey);
            } catch (RuntimeException ignored) {
                // A sensor that throws just leaves its key out of the shown world state; keep the debug packet alive.
            }
        }
    }

    private static @Nullable ReadableWorldState buildDebugWorldState(
        LivingEntity livingEntity,
        @Nullable Graph<LivingEntity> graph,
        @Nullable ReadableWorldState currentWorldState
    ) {
        if (graph == null) {
            return currentWorldState;
        }

        var debugWorldState = new SensingWorldState<>(graph);
        debugWorldState.setActor(livingEntity);

        if (currentWorldState != null) {
            debugWorldState.setAll(currentWorldState.getMap());
        }

        populateSensorValues(graph, debugWorldState);
        return debugWorldState;
    }

    private static String currentActionName(Plan<LivingEntity> plan) {
        var index = plan.getCurrentActionIndex();
        var actions = plan.getActions();

        if (index < 0 || index >= actions.size()) {
            return "<none>";
        }

        return actions.get(index).getName();
    }

    private static void clampSelection(GOAPDebugTrackingState state, int agentCount) {
        if (state.selectedIndex() >= agentCount && agentCount > 0) {
            state.setSelectedIndex(0);
        }
    }

    private static int clampWorldStatePage(GOAPDebugTrackingState state, List<GOAPAgentDebugData> agents) {
        var wsPage = state.worldStatePage();

        if (!state.worldStateAutoPage() && !agents.isEmpty() && state.selectedIndex() < agents.size()) {
            var selectedAgent = agents.get(state.selectedIndex());
            var totalPages = Math.max(
                1,
                (selectedAgent.worldState().size() + GOAPDebugTracker.getWorldStatePageSize() - 1)
                    / GOAPDebugTracker.getWorldStatePageSize()
            );
            wsPage = ((wsPage % totalPages) + totalPages) % totalPages;
            state.setWorldStatePage(wsPage);
        }

        return wsPage;
    }

    private static Map<String, String> snapshotWorldState(ReadableWorldState worldState) {
        var result = new TreeMap<String, String>();

        for (var entry : worldState.getMap().entrySet()) {
            result.put(truncate(entry.getKey().id()), truncate(String.valueOf(entry.getValue())));
        }

        return result;
    }

    static String truncate(String value) {
        return truncate(value, MAX_LABEL_LENGTH);
    }

    private static String truncateDetail(String value) {
        return truncate(value, MAX_DETAIL_LENGTH);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "null";
        }

        return value.length() > maxLength ? value.substring(0, maxLength) + "..." : value;
    }

    private static @Nullable Entity resolveEntity(MinecraftServer server, UUID entityUuid) {
        for (var level : server.getAllLevels()) {
            var entity = level.getEntity(entityUuid);

            if (entity != null) {
                return entity;
            }
        }

        return null;
    }
}
