package com.blib.mod.client.render.goap;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.blib.api.common.pathfinding.v1.debug.DebugNodeEntry;
import com.blib.mod.BLib;
import com.blib.mod.client.render.debug.PathfindingDebugState;
import com.blib.mod.client.render.goap.model.GOAPAgentDebugData;
import com.blib.mod.client.render.goap.model.GOAPPlanDebugData;
import com.blib.mod.client.render.goap.model.GOAPPlanSearchResultData;
import com.blib.mod.common.network.packet.C2SGOAPTrackPayload;

/**
 * The GOAP debug viewer. {@code /blibclient goap} tracks the mob you are looking at (operators only; the server refuses
 * anyone else), and this draws what the server sends for it: a panel on the left of the screen (goal, plan, world state
 * in pages, the last plan searches) and, in the world, the mob's current path and target. Running the command again, or
 * with nothing in view, stops it.
 */
@ApiStatus.Internal
public final class GOAPDebugClient {

    /** How far ahead the look picks a mob. */
    private static final double PICK_RANGE = 64.0D;

    private static final int PANEL_X = 4;

    private static final int PANEL_Y = 4;

    private static final int PANEL_MAX_WIDTH = 260;

    private static final int PADDING = 4;

    private static final int LINE = 10;

    private static final int BACKGROUND = 0xC0101010;

    private static final int BORDER = 0xFF5A5A5A;

    private static final int WHITE = 0xFFFFFFFF;

    private static final int GREY = 0xFFAAAAAA;

    private static final int YELLOW = 0xFFFFE066;

    private static final int CYAN = 0xFF66DDFF;

    private static final int RED = 0xFFFF7766;

    /** Plan searches shown at the bottom of the panel. */
    private static final int SEARCHES_SHOWN = 3;

    private static int trackedEntityId = -1;

    private static int worldStatePage;

    private static WeakReference<ClientLevel> trackedLevel = new WeakReference<>(null);

    private GOAPDebugClient() {}

    /** {@code /blibclient goap}: start tracking the mob in view, or stop. Returns the message for the chat. */
    public static Component toggle() {
        var minecraft = Minecraft.getInstance();
        var player = minecraft.player;

        if (player == null || minecraft.level == null) {
            return Component.literal("Not in a world.");
        }

        if (trackedEntityId != -1) {
            stop();
            return Component.literal("GOAP debug stopped.");
        }

        var eye = player.getEyePosition();
        var end = eye.add(player.getViewVector(1.0F).scale(PICK_RANGE));
        var blockHit = minecraft.level.clip(
            new net.minecraft.world.level.ClipContext(
                eye,
                end,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,
                player
            )
        );
        var reach = blockHit.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? end : blockHit.getLocation();
        var hit = ProjectileUtil.getEntityHitResult(
            player,
            eye,
            reach,
            player.getBoundingBox().expandTowards(reach.subtract(eye)).inflate(1.0D),
            entity -> entity instanceof LivingEntity && entity != player && !entity.isSpectator(),
            eye.distanceToSqr(reach)
        );

        if (hit == null) {
            return Component.literal("Look at a mob to track it.");
        }

        trackedEntityId = hit.getEntity().getId();
        worldStatePage = 0;
        trackedLevel = new WeakReference<>(minecraft.level);
        GOAPDebugState.INSTANCE.clear();
        PathfindingDebugState.INSTANCE.clear();
        BLib.MOD.networking().sendToServer(new C2SGOAPTrackPayload(List.of(trackedEntityId)));

        return Component.literal(
            "GOAP debug tracking " + hit.getEntity().getName().getString()
                + ". Nothing shows if it has no GOAP brain or you are not an operator."
        );
    }

    /** {@code /blibclient goap next} or {@code prev}: turn the world state page. */
    public static Component turnPage(int by) {
        if (trackedEntityId == -1) {
            return Component.literal("Not tracking anything. Look at a mob and run /blibclient goap.");
        }

        worldStatePage = Math.max(0, worldStatePage + by);
        return Component.literal("World state page " + (worldStatePage + 1) + ".");
    }

    /**
     * The server dropped the tracking itself (the mob died, unloaded or is in another world) and said so with an empty
     * payload: stop showing its last state. Nothing is sent back, the server has already forgotten it.
     */
    public static void serverDropped() {
        trackedEntityId = -1;
        worldStatePage = 0;
        trackedLevel = new WeakReference<>(null);
        GOAPDebugState.INSTANCE.clear();
        PathfindingDebugState.INSTANCE.clear();
        var player = Minecraft.getInstance().player;

        if (player != null) {
            player.displayClientMessage(Component.literal("GOAP debug: that mob is gone, tracking stopped."), true);
        }
    }

    private static void stop() {
        if (trackedEntityId != -1 && Minecraft.getInstance().getConnection() != null) {
            BLib.MOD.networking().sendToServer(new C2SGOAPTrackPayload(List.of()));
        }

        trackedEntityId = -1;
        worldStatePage = 0;
        trackedLevel = new WeakReference<>(null);
        GOAPDebugState.INSTANCE.clear();
        PathfindingDebugState.INSTANCE.clear();
    }

    /**
     * Leaving or changing world drops the tracking. On a world change the connection is still up, so the server is
     * told; on a disconnect it drops the tracking itself (see GOAPDebugTracker.tick).
     */
    private static boolean stillTracking(Minecraft minecraft) {
        if (trackedEntityId == -1) {
            return false;
        }

        if (minecraft.level == null || trackedLevel.get() != minecraft.level) {
            if (minecraft.level != null && minecraft.getConnection() != null) {
                BLib.MOD.networking().sendToServer(new C2SGOAPTrackPayload(List.of()));
            }

            trackedEntityId = -1;
            worldStatePage = 0;
            trackedLevel = new WeakReference<>(null);
            return false;
        }

        return true;
    }

    private static @Nullable GOAPAgentDebugData trackedAgent() {
        var payload = GOAPDebugState.INSTANCE.latestPayload();

        if (payload == null) {
            return null;
        }

        for (var agent : payload.agents()) {
            if (agent.entityId() == trackedEntityId) {
                return agent;
            }
        }

        return null;
    }

    // ------------------------------------------------------------------------------------------------ the panel

    public static void renderHud(GuiGraphics graphics) {
        var minecraft = Minecraft.getInstance();

        if (!stillTracking(minecraft) || minecraft.options.hideGui) {
            return;
        }

        var font = minecraft.font;
        var screenWidth = graphics.guiWidth();
        var screenHeight = graphics.guiHeight();
        var width = Math.min(PANEL_MAX_WIDTH, screenWidth / 2 - PANEL_X);
        var textWidth = width - PADDING * 2;
        var maxLines = Math.max(4, (screenHeight - PANEL_Y * 2 - PADDING * 2) / LINE);
        var lines = new ArrayList<Line>();
        var agent = trackedAgent();

        if (agent == null) {
            lines.add(new Line("GOAP debug: waiting for the server...", GREY));
            lines.add(new Line("(no GOAP brain, or not an operator)", GREY));
        } else {
            lines.add(new Line(agent.entityName() + "  " + agent.posX() + " " + agent.posY() + " " + agent.posZ(), WHITE));
            addPlan(lines, agent);
            var reserved = Math.min(SEARCHES_SHOWN * 2 + 1, Math.max(0, maxLines - lines.size() - 3));
            addWorldState(lines, agent.worldState(), maxLines - lines.size() - reserved);
            addSearches(lines, agent, maxLines - lines.size());
        }

        while (lines.size() > maxLines) {
            lines.remove(lines.size() - 1);
        }

        var height = lines.size() * LINE + PADDING * 2 - 1;
        graphics.fill(PANEL_X, PANEL_Y, PANEL_X + width, PANEL_Y + height, BACKGROUND);
        graphics.renderOutline(PANEL_X, PANEL_Y, width, height, BORDER);

        var y = PANEL_Y + PADDING;

        for (var line : lines) {
            // Cut to the frame: text never runs past the panel's border.
            graphics.drawString(font, fit(font, line.text(), textWidth), PANEL_X + PADDING, y, line.colour(), false);
            y += LINE;
        }
    }

    private static void addPlan(List<Line> lines, GOAPAgentDebugData agent) {
        if (!agent.hasPlan() || agent.plans().isEmpty()) {
            lines.add(new Line("Goal: none (no plan)", RED));
            return;
        }

        GOAPPlanDebugData plan = agent.plans().get(0);
        lines.add(new Line("Goal: " + plan.goalName() + "  [" + plan.planState() + "]", YELLOW));

        var actions = plan.actionNames();

        for (var i = 0; i < actions.size(); i++) {
            if (i == plan.currentActionIndex()) {
                lines.add(new Line(" > " + actions.get(i) + "  (" + plan.actionTick() + " ticks)", YELLOW));
            } else {
                lines.add(new Line("   " + actions.get(i), i < plan.currentActionIndex() ? 0xFF777777 : GREY));
            }
        }
    }

    private static void addWorldState(List<Line> lines, Map<String, String> worldState, int rows) {
        if (rows < 2 || worldState.isEmpty()) {
            return;
        }

        var perPage = rows - 1;
        var pages = Math.max(1, (worldState.size() + perPage - 1) / perPage);
        worldStatePage = Math.min(worldStatePage, pages - 1);
        lines.add(new Line("World state  page " + (worldStatePage + 1) + "/" + pages + "  (/blibclient goap next|prev)", CYAN));

        var index = 0;
        var first = worldStatePage * perPage;

        for (var entry : worldState.entrySet()) {
            if (index >= first && index < first + perPage) {
                lines.add(new Line(" " + entry.getKey() + " = " + entry.getValue(), GREY));
            }

            index++;
        }
    }

    private static void addSearches(List<Line> lines, GOAPAgentDebugData agent, int rows) {
        var searches = agent.graph().agentDiagnostics().planSearches();

        if (rows < 2 || searches.isEmpty()) {
            return;
        }

        var limit = lines.size() + rows;
        lines.add(new Line("Last plan searches", CYAN));

        var shown = 0;

        for (var i = searches.size() - 1; i >= 0 && shown < SEARCHES_SHOWN && lines.size() < limit; i--) {
            GOAPPlanSearchResultData search = searches.get(i);
            lines.add(new Line(" " + search.goalName() + ": " + search.status(), search.selectedActions().isEmpty() ? RED : GREY));

            if (!search.rootUnsatisfiedConditions().isEmpty()) {
                lines.add(new Line("   unmet: " + String.join(", ", search.rootUnsatisfiedConditions()), GREY));
            }

            shown++;
        }
    }

    private static String fit(Font font, String text, int width) {
        if (font.width(text) <= width) {
            return text;
        }

        return font.plainSubstrByWidth(text, width - font.width("...")) + "...";
    }

    private record Line(
        String text,
        int colour
    ) {}

    // ------------------------------------------------------------------------------------------------ in the world

    /** The tracked mob's path (a box per node, the current one highlighted) and its target. Camera-relative. */
    public static void renderWorld(PoseStack poseStack, Vec3 camera) {
        var minecraft = Minecraft.getInstance();

        if (!stillTracking(minecraft)) {
            return;
        }

        var nav = PathfindingDebugState.INSTANCE.latestPayload();

        if (nav == null || nav.entityId() != trackedEntityId) {
            return;
        }

        var consumer = Tesselator.getInstance().begin(VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL);

        poseStack.pushPose();
        poseStack.translate(-camera.x, -camera.y, -camera.z);

        for (DebugNodeEntry node : nav.windowNodes()) {
            var current = node.pathIndex() == nav.currentNodeIndex();
            var inset = current ? 0.15D : 0.3D;
            LevelRenderer.renderLineBox(
                poseStack,
                consumer,
                node.x() + inset,
                node.y(),
                node.z() + inset,
                node.x() + 1 - inset,
                node.y() + (current ? 0.6D : 0.3D),
                node.z() + 1 - inset,
                current ? 1.0F : 0.2F,
                current ? 0.9F : 0.8F,
                current ? 0.2F : 1.0F,
                1.0F
            );
        }

        if (nav.hasTarget()) {
            LevelRenderer.renderLineBox(
                poseStack,
                consumer,
                nav.targetX(),
                nav.targetY(),
                nav.targetZ(),
                nav.targetX() + 1,
                nav.targetY() + 1,
                nav.targetZ() + 1,
                1.0F,
                0.3F,
                0.3F,
                1.0F
            );
        }

        poseStack.popPose();

        var mesh = consumer.build();

        if (mesh == null) {
            return;
        }

        // Drawn on its own with depth testing off, so the path shows through terrain (as the hive wireframe does).
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getRendertypeLinesShader);
        RenderSystem.lineWidth(2.0F);

        BufferUploader.drawWithShader(mesh);

        RenderSystem.lineWidth(1.0F);
        RenderSystem.enableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }
}
