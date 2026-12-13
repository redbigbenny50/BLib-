package com.blib.api.client.faction_hub.v1;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The faction hub screen, drawn at the mockup's exact 480x240 positions in the vanilla font, one hub unit per GUI pixel
 * (shrunk evenly only if the window is too small). Rectangle and line coordinates are inclusive, so 4 to 24 covers 21
 * pixels. Keep new text inside its frame.
 */
public class FactionHubScreen extends Screen {

    public static final int W = 480;

    public static final int H = 240;

    private static final int CENTRE = 238;

    private static final int LIST_ROWS = 6;

    /** GLFW key codes for Q and E: the tab keys shown beside the tabs. */
    private static final int KEY_Q = 81;

    private static final int KEY_E = 69;

    private static final int CARD_W = 62;

    private static final int CARD_H = 96;

    private static final int CARD_Y = 54;

    private static final int RX0 = 348;

    private static final int RX1 = 475;

    private static final ResourceLocation CAUTION = ResourceLocation.fromNamespaceAndPath("blib", "textures/gui/faction_hub/caution.png");

    /** The mockup's 4x4 ordered dither for the planet's shading. */
    private static final int[][] BAYER = { { 0, 8, 2, 10 }, { 12, 4, 14, 6 }, { 3, 11, 1, 9 }, { 15, 7, 13, 5 } };

    /** One planet picture per page colour, painted once. */
    private static final Map<FactionHubSlot, ResourceLocation> BACKDROPS = new EnumMap<>(FactionHubSlot.class);

    private FactionHubSlot slot;

    private int tab;

    private int entry;

    private int button = -1;

    private int listTop;

    private int cardFirst;

    /** The first line of an {@link FactionHubView.Article} in view, and the last value it can take. */
    private int articleTop;

    private int articleMaxTop;

    /** The first info-panel line in view, the last value it can take, and the panel it belongs to. */
    private int panelTop;

    private int panelMaxTop;

    private @Nullable String panelSeenName;

    private @Nullable List<FactionHubInfo> panelSeenInfo;

    private float scale = 1.0F;

    private float originX;

    private float originY;

    private final Painter painter = new Painter();

    public FactionHubScreen(FactionHubSlot slot) {
        super(Component.translatable("screen.blib.faction_hub"));
        select(slot);
    }

    private void select(FactionHubSlot slot) {
        this.slot = slot;
        tab = 0;
        button = -1;
        articleTop = 0;
        listTop = 0;
        cardFirst = 0;
        var module = FactionHub.module(slot);
        entry = 0;

        if (module != null) {
            entry = Math.max(0, module.memberIndex());
            follow(module);
            module.onOpen();
        }

        FactionHub.remember(slot);
    }

    /**
     * One line under the page: how to turn reputation chat off. Shown only when that game rule is registered, which
     * only avp_predator does; without it the command would fail with an unknown rule.
     */
    private static final String FOOTER = "Reputation messages in chat: /gamerule repnotice false turns them off";

    private static final String FOOTER_RULE = "repnotice";

    private static @Nullable Boolean footerRuleRegistered;

    /** Whether the game rule the footer names exists. Game rules are registered at startup, so this is checked once. */
    private static boolean showFooter() {
        if (footerRuleRegistered == null) {
            var found = new boolean[1];
            net.minecraft.world.level.GameRules.visitGameRuleTypes(
                new net.minecraft.world.level.GameRules.GameRuleTypeVisitor() {

                    @Override
                    public <V extends net.minecraft.world.level.GameRules.Value<V>> void visit(
                        net.minecraft.world.level.GameRules.Key<V> key,
                        net.minecraft.world.level.GameRules.Type<V> type
                    ) {
                        if (FOOTER_RULE.equals(key.getId())) {
                            found[0] = true;
                        }
                    }
                }
            );
            footerRuleRegistered = found[0];
        }

        return footerRuleRegistered;
    }

    /** The page and the footer line under it. */
    private static final int FOOTER_H = 12;

    @Override
    protected void init() {
        var footerHeight = showFooter() ? FOOTER_H : 0;
        scale = Math.min(1.0F, Math.min(width / (float) W, height / (float) (H + footerHeight)));
        originX = (width - W * scale) / 2.0F;
        originY = (height - (H + footerHeight) * scale) / 2.0F;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------------------------------------ drawing

    @Override
    public void render(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(originX, originY, 0.0F);
        pose.scale(scale, scale, 1.0F);
        painter.graphics = graphics;
        var module = FactionHub.module(slot);

        if (module == null) {
            drawLocked(slot.palette());
        } else {
            drawPage(module, slot.palette());
        }

        if (showFooter()) {
            painter.box(0, H + 1, W - 1, H + FOOTER_H - 1, slot.palette().d1(), slot.palette().bg());
            painter.ctext(W / 2 + 1, H + 2, FOOTER, slot.palette().mid());
        }
        pose.popPose();
    }

    private void drawLocked(FactionHubPalette p) {
        var g = painter;
        g.fillRect(0, 0, W - 1, H - 1, p.bg());
        drawFrame(p, "LOCKED", List.of("-", "-", "-", "-"), -1, List.of(), -1, -1, true);
        drawBackdrop(p);
        g.box(CENTRE - 96, 64, CENTRE + 96, 150, p.mid(), p.bg());
        var lx = CENTRE;
        var ly = 84;
        g.fillRect(lx - 7, ly, lx + 7, ly + 11, p.hi());
        g.fillRect(lx - 1, ly + 3, lx + 1, ly + 8, p.bg());
        g.fillRect(lx - 5, ly - 7, lx - 4, ly, p.hi());
        g.fillRect(lx + 4, ly - 7, lx + 5, ly, p.hi());
        g.fillRect(lx - 4, ly - 9, lx + 4, ly - 8, p.hi());
        var lines = List.of("MODULE NOT INSTALLED", "INSTALL " + slot.modName(), "TO UNLOCK THIS PAGE");

        for (var k = 0; k < lines.size(); k++) {
            g.ctext(CENTRE + 1, 106 + k * 12, lines.get(k), k == 0 ? p.hi() : p.mid());
        }

        drawBanner(p, slot.banner(), null, null, null);
        drawPanel(p, "NO DATA", List.of(FactionHubInfo.text("Install " + modTitle() + " to see its factions here.")), List.of(), -1, null);
        g.box(0, 0, W - 1, H - 1, p.d1(), null);
    }

    private String modTitle() {
        var name = slot.modName();
        return "AVP " + name.substring(4, 5) + name.substring(5).toLowerCase(java.util.Locale.ROOT);
    }

    private void drawPage(FactionHubModule module, FactionHubPalette p) {
        var g = painter;
        var entries = module.entries();
        entry = Math.min(entry, Math.max(0, entries.size() - 1));
        var view = module.view(tab, entry, button);
        g.fillRect(0, 0, W - 1, H - 1, p.bg());
        var names = new ArrayList<String>();

        for (var e : entries) {
            names.add(e.name());
        }

        drawFrame(p, module.title(), module.tabs(), tab, names, entry, module.memberIndex(), false);
        drawBackdrop(p);
        var selected = entries.isEmpty() ? null : entries.get(entry);
        var panelName = selected == null ? "" : selected.name();
        var panelInfo = selected == null ? List.<FactionHubInfo>of() : selected.info();
        var panelButtons = module.buttons();

        if (view instanceof FactionHubView.Shop shop) {
            drawShop(p, shop);
            drawPanel(p, shop.panel().name(), shop.panel().info(), shop.panel().buttons(), -1, shop.preview());
            g.box(0, 0, W - 1, H - 1, p.d1(), null);
            return;
        }

        if (view instanceof FactionHubView.Overview overview) {
            drawOverview(p, overview);
        } else if (view instanceof FactionHubView.Article article) {
            drawArticle(p, article);
        } else if (view instanceof FactionHubView.Wip wip) {
            drawWip(p, wip.lines());
            drawBanner(p, module.slot().banner(), module.subtitle(), module.subtitleTexture(), module.counter());

            if (wip.panel() != null) {
                panelName = wip.panel().name();
                panelInfo = wip.panel().info();
                panelButtons = wip.panel().buttons();
            }
        } else {
            drawCards(module, p, entries);
            drawBanner(p, module.slot().banner(), module.subtitle(), module.subtitleTexture(), module.counter());
        }

        drawPanel(p, panelName, panelInfo, panelButtons, button, null);
        g.box(0, 0, W - 1, H - 1, p.d1(), null);
    }

    /** The mockup's shop: header, categories, a 4x2 grid of 49x62 cards, the pager. */
    private void drawShop(FactionHubPalette p, FactionHubView.Shop shop) {
        var g = painter;
        var x0 = 138;
        var x1 = 338;
        g.box(x0, 33, x1, 49, p.mid(), p.bg());
        g.text(x0 + 6, 38, shop.title(), p.hi(), 1, 0);
        g.text(x1 - 6 - g.tw(shop.counter()), 38, shop.counter(), p.hi(), 1, 0);
        var x = x0;

        for (var i = 0; i < shop.categories().size(); i++) {
            var name = shop.categories().get(i);
            var w = g.tw(name) + 10;
            g.button(p, x, 53, x + w, 66, name, i == shop.category(), true, false);
            x += w + 3;
        }

        for (var i = 0; i < shop.items().size() && i < shop.perPage(); i++) {
            var item = shop.items().get(i);
            var c = shop.card(i);
            var cx = c[0];
            var cy = c[1];
            var cw = c[2];
            var ch = c[3];
            var mid = cx + (cw + 1) / 2;
            var sel = i == shop.selected();
            g.box(cx, cy, cx + cw, cy + ch, sel ? p.hi() : p.mid(), p.bg());
            g.item(item.icon(), mid - 17, cy + 3);
            var col = item.dim() ? p.mid() : p.hi();

            if (shop.columns() == 3) {
                // Text is never wider than its frame: a long name wraps onto a second line instead.
                var lines = g.wrap(item.name(), cw - 6);

                for (var l = 0; l < lines.size() && l < 2; l++) {
                    g.ctext(mid, cy + 38 + l * 9, lines.get(l), col);
                }

                g.line(cx, cy + 57, cx + cw, cy + 57, sel ? p.hi() : p.mid());
                g.ctext(mid, cy + 60, item.price(), col);
            } else {
                g.ctext(mid, cy + 38, item.name(), col);
                g.line(cx, cy + 48, cx + cw, cy + 48, sel ? p.hi() : p.mid());
                g.ctext(mid, cy + 52, item.price(), col);
            }
        }

        // The mockup's pager; a three-column page that fits on one page has none.
        if (shop.columns() != 3 || shop.pages() > 1) {
            g.arrow(p, 190, 214, -1);
            g.ctext(239, 218, "PAGE " + (shop.page() + 1) + "/" + Math.max(1, shop.pages()), p.hi());
            g.arrow(p, 274, 214, 1);
        }
    }

    /** Top bar, tabs, the list, its scroll bar and the module buttons - everything around the middle and the panel. */
    private void drawFrame(
        FactionHubPalette p,
        String title,
        List<String> tabs,
        int selectedTab,
        List<String> list,
        int selected,
        int member,
        boolean locked
    ) {
        var g = painter;
        g.box(4, 4, 4 + g.tw(title) * 2 + 12, 24, p.mid(), null);
        g.text(10, 7, title, p.hi(), 2, 0);
        var tx0 = 150;
        var twd = (456 - tx0) / tabs.size();
        g.box(134, 7, 146, 21, p.hi(), null);
        g.ctext(141, 10, "Q", p.hi());
        g.box(460, 7, 472, 21, p.hi(), null);
        g.ctext(467, 10, "E", p.hi());

        for (var i = 0; i < tabs.size(); i++) {
            g.button(p, tx0 + i * twd, 7, tx0 + (i + 1) * twd, 21, tabs.get(i), i == selectedTab, true, false);
        }

        g.line(2, 28, W - 3, 28, p.mid());
        g.line(132, 28, 132, H - 3, p.mid());

        for (var row = 0; row < LIST_ROWS && listTop + row < list.size(); row++) {
            var i = listTop + row;
            g.button(p, 4, 33 + row * 15, 120, 33 + row * 15 + 12, list.get(i), i == selected && !locked, false, false);

            if (i == member) {
                var my = 33 + row * 15 + 4;
                g.diamond(112, my, i == selected && !locked ? p.bg() : p.hi());
            }
        }

        // The scroll bar: the thumb shows which rows are in view.
        g.box(123, 33, 129, 120, p.d1(), null);
        var thumbTop = 42;
        var thumbBottom = 62;

        if (list.size() > LIST_ROWS) {
            var track = 111 - 42;
            var length = Math.max(8, track * LIST_ROWS / list.size());
            thumbTop = 42 + (track - length) * listTop / (list.size() - LIST_ROWS);
            thumbBottom = thumbTop + length - 1;
        }

        g.fillRect(125, thumbTop, 127, thumbBottom, p.mid());
        g.triangleUp(126, 39, p.hi());
        g.triangleDown(126, 114, p.hi());
        g.line(4, 126, 128, 126, p.mid());
        g.text(5, 131, "MODULES", p.mid(), 1, 0);

        for (var i = 0; i < FactionHubSlot.values().length; i++) {
            var s = FactionHubSlot.values()[i];
            g.button(p, 4, 143 + i * 18, 128, 143 + i * 18 + 14, s.label(), s == slot, false, false);
        }

        g.line(343, 28, 343, H - 3, p.mid());
    }

    private void drawBackdrop(FactionHubPalette p) {
        var texture = BACKDROPS.computeIfAbsent(slot, s -> paintBackdrop(s, p));
        RenderSystem.enableBlend();
        painter.graphics.blit(texture, 134, 30, 0, 0, 209, 207, 209, 207);
    }

    /** The mockup's planet: a grid, then a dithered lit sphere in the page's four darker shades. */
    private static ResourceLocation paintBackdrop(FactionHubSlot slot, FactionHubPalette p) {
        var x0 = 134;
        var y0 = 30;
        var x1 = 342;
        var y1 = H - 4;
        var image = new NativeImage(x1 - x0 + 1, y1 - y0 + 1, false);
        var cx = x1 + 40;
        var cy = y1 + 30;
        var r = 230.0;
        int[] shades = { p.bg(), p.d2(), p.d1(), p.mid() };

        for (var y = y0; y <= y1; y++) {
            for (var x = x0; x <= x1; x++) {
                var c = p.bg();

                if (x % 4 == 0 || y % 4 == 0) {
                    c = (x + y) % 2 == 0 ? p.d2() : p.bg();
                }

                var dd = Math.hypot(x - cx, y - cy);

                if (dd < r) {
                    var lit = ((cx - x) + (cy - y)) / (2.0 * r);
                    var v = 0.25 + 0.9 * lit + 0.15 * Math.sin(x * 0.21) * Math.sin(y * 0.17);
                    var lv = v * 3.0;
                    var i = (int) lv;
                    var f = lv - i;

                    if (f > (BAYER[y % 4][x % 4] + 0.5) / 16.0) {
                        i++;
                    }

                    c = shades[Math.max(0, Math.min(3, i))];

                    if (dd > r - 1.5) {
                        c = p.mid();
                    }
                }

                // NativeImage is ABGR.
                image.setPixelRGBA(x - x0, y - y0, 0xFF000000 | (c & 0xFF) << 16 | (c & 0xFF00) | (c >> 16 & 0xFF));
            }
        }

        var location = ResourceLocation.fromNamespaceAndPath(
            "blib",
            "dynamic/faction_hub_" + slot.name().toLowerCase(java.util.Locale.ROOT)
        );
        Minecraft.getInstance().getTextureManager().register(location, new DynamicTexture(image));
        return location;
    }

    private void drawCards(FactionHubModule module, FactionHubPalette p, List<FactionHubEntry> entries) {
        var g = painter;

        for (var i = 0; i < 3 && cardFirst + i < entries.size(); i++) {
            var index = cardFirst + i;
            drawCard(p, 138 + i * 67, CARD_Y, entries.get(index), index == entry);

            if (index == module.memberIndex()) {
                var mx = 138 + i * 67 + 31;
                var my = CARD_Y + 72;
                var half = g.tw("MEMBER") / 2;
                g.box(mx - half - 4, my - 3, mx + half + 4, my + 9, p.hi(), p.bg());
                g.ctext(mx + 1, my, "MEMBER", p.hi());
            }
        }

        g.arrow(p, 137, 33, -1);
        g.arrow(p, 327, 33, 1);
    }

    private void drawCard(FactionHubPalette p, int x, int y, FactionHubEntry e, boolean selected) {
        var g = painter;
        // The planet shows through, darkened: 62% of the background over it.
        g.fillRect(x, y, x + CARD_W, y + CARD_H, (158 << 24) | (p.bg() & 0xFFFFFF));
        g.box(x, y, x + CARD_W, y + CARD_H, selected ? p.hi() : p.mid(), null);

        if (selected) {
            g.box(x + 2, y + 2, x + CARD_W - 2, y + CARD_H - 2, p.mid(), null);
            int[][] corners = {
                { x - 3, y - 3, 1, 1 },
                { x + CARD_W + 3, y - 3, -1, 1 },
                { x - 3, y + CARD_H + 3, 1, -1 },
                { x + CARD_W + 3, y + CARD_H + 3, -1, -1 } };

            for (var c : corners) {
                var cx = c[0];
                var cy = c[1];
                var sx = c[2];
                var sy = c[3];
                g.line(cx, cy, cx + 6 * sx, cy, p.hi());
                g.line(cx, cy, cx, cy + 6 * sy, p.hi());
                g.line(cx, cy + sy, cx + 6 * sx, cy + sy, p.hi());
                g.line(cx + sx, cy, cx + sx, cy + 6 * sy, p.hi());
            }
        }

        var label = e.cardLabel();
        var tight = e.tightLabel();

        if (e.emblem() != null) {
            e.emblem().draw(g, g.graphics, p, x + CARD_W / 2, label.isEmpty() ? y + 44 : (tight ? y + 33 : y + 30));
        }

        var lines = label.isEmpty() ? new String[0] : label.split("\n");
        var yy = tight ? y + 57 : y + CARD_H - 12 - 9 * lines.length;

        for (var l : lines) {
            g.ctext(x + CARD_W / 2 + 1, yy, l, p.hi());
            yy += 9;
        }

        for (var k = x + 8; k < x + CARD_W - 7; k += 2) {
            g.line(k, y + CARD_H - 8, k, y + CARD_H - 6, (k / 2) % 5 != 0 ? p.mid() : p.hi());
        }
    }

    private void drawWip(FactionHubPalette p, List<String> lines) {
        var g = painter;
        var bx0 = CENTRE - 96;
        var bx1 = CENTRE + 96;
        var by0 = 40;
        var by1 = 160;
        g.box(bx0, by0, bx1, by1, p.mid(), p.bg());
        g.hazard(bx0 + 3, bx1 - 2, by0 + 3, p.mid());
        g.hazard(bx0 + 3, bx1 - 2, by1 - 8, p.mid());
        g.tinted(CAUTION, CENTRE - 22, by0 + 19, 44, 38, p.hi());

        for (var k = 0; k < lines.size(); k++) {
            g.ctext(CENTRE + 1, by0 + 64 + k * 12, lines.get(k), k == 0 ? p.hi() : p.mid());
        }
    }

    /** The striped banner, then the subtitle (text or picture) and the counter box. */
    private void drawBanner(
        FactionHubPalette p,
        String banner,
        @Nullable String subtitle,
        @Nullable ResourceLocation subtitleTexture,
        @Nullable String counter
    ) {
        var g = painter;
        var bw = g.tw(banner) * 2;
        g.fillRect(CENTRE - bw / 2 - 6, 170, CENTRE + bw / 2 + 6, 193, p.bg());
        g.text(CENTRE + 1 - bw / 2, 174, banner, p.hi(), 2, 2);
        var sy = 206;

        if (subtitleTexture != null) {
            RenderSystem.enableBlend();
            g.graphics.blit(subtitleTexture, CENTRE - 68, sy - 2, 0, 0, 135, 13, 135, 13);
        } else if (subtitle != null) {
            var sw = g.tw(subtitle);
            g.fillRect(CENTRE - sw / 2 - 4, sy - 2, CENTRE + sw / 2 + 4, sy + 10, p.bg());
            g.ctext(CENTRE + 1, sy, subtitle, p.mid());
        }

        if (counter != null) {
            var cw = g.tw(counter);
            g.box(CENTRE - cw / 2 - 6, 220, CENTRE + cw / 2 + 6, 232, p.mid(), p.bg());
            g.ctext(CENTRE + 1, 222, counter, p.hi());
        }
    }

    // The article page: the overview's frame, a column of text and a scroll bar like the list's.
    private static final int ARTICLE_X0 = 138;

    private static final int ARTICLE_X1 = 338;

    private static final int ARTICLE_Y0 = 53;

    private static final int ARTICLE_Y1 = H - 7;

    /** The scroll bar's left edge; the text column ends 3 pixels before it. */
    private static final int ARTICLE_BAR_X0 = ARTICLE_X1 - 6;

    /** One laid-out line: what it is, its text (and value), and its top and height in the whole column. */
    private record ArticleLine(
        int kind,
        String text,
        String value,
        boolean dim,
        int top,
        int height
    ) {}

    private static final int LINE_HEADING = 0;

    private static final int LINE_TEXT = 1;

    private static final int LINE_ROW = 2;

    private List<ArticleLine> layoutArticle(FactionHubView.Article article) {
        var g = painter;
        var width = ARTICLE_BAR_X0 - 3 - ARTICLE_X0;
        var lines = new ArrayList<ArticleLine>();
        var y = 0;
        FactionHubView.ArticleBlock previous = null;

        for (var block : article.blocks()) {
            switch (block) {
                case FactionHubView.Heading heading -> {
                    // A gap before every heading but the first, as in the mockup.
                    if (previous != null) {
                        y += previous instanceof FactionHubView.Paragraph ? 2 : 6;
                    }

                    lines.add(new ArticleLine(LINE_HEADING, heading.text(), "", false, y, 14));
                    y += 14;
                }
                case FactionHubView.Paragraph paragraph -> {
                    for (var l : g.wrap(paragraph.text(), width - 6)) {
                        lines.add(new ArticleLine(LINE_TEXT, l, "", false, y, 9));
                        y += 9;
                    }

                    y += 4;
                }
                case FactionHubView.Row row -> {
                    lines.add(new ArticleLine(LINE_ROW, row.label(), row.value(), row.dim(), y, 10));
                    y += 10;
                }
            }

            previous = block;
        }

        return lines;
    }

    private void drawArticle(FactionHubPalette p, FactionHubView.Article article) {
        var g = painter;
        var x0 = ARTICLE_X0;
        var x1 = ARTICLE_X1;
        g.fillRect(x0, 33, x1, H - 6, p.bg());
        g.box(x0, 33, x1, 49, p.mid(), null);
        g.text(x0 + 6, 38, article.title(), p.hi(), 1, 0);

        var lines = layoutArticle(article);
        var view = ARTICLE_Y1 - ARTICLE_Y0 + 1;

        // The furthest it scrolls: the first line from which everything left fits in view.
        articleMaxTop = 0;

        if (!lines.isEmpty()) {
            var last = lines.get(lines.size() - 1);
            var end = last.top() + last.height();

            while (articleMaxTop < lines.size() - 1 && end - lines.get(articleMaxTop).top() > view) {
                articleMaxTop++;
            }
        }

        articleTop = Math.max(0, Math.min(articleTop, articleMaxTop));
        var right = ARTICLE_BAR_X0 - 3;

        // Whole lines only: a line that would cross the bottom edge is not drawn, so no text spills past the frame.
        if (!lines.isEmpty()) {
            var base = lines.get(articleTop).top();

            for (var i = articleTop; i < lines.size(); i++) {
                var line = lines.get(i);
                var y = ARTICLE_Y0 + line.top() - base;

                if (y + line.height() - 1 > ARTICLE_Y1) {
                    break;
                }

                switch (line.kind()) {
                    case LINE_HEADING -> {
                        g.text(x0 + 2, y, line.text(), p.mid(), 1, 0);
                        g.line(x0 + 2, y + 10, right, y + 10, p.d1());
                    }
                    case LINE_TEXT -> g.text(x0 + 3, y, line.text(), p.hi(), 1, 0);
                    default -> {
                        g.text(x0 + 3, y, line.text(), p.hi(), 1, 0);
                        g.text(right - g.tw(line.value()), y, line.value(), line.dim() ? p.mid() : p.hi(), 1, 0);
                    }
                }
            }
        }

        // The scroll bar, drawn like the list's: the thumb shows how far down the page is.
        var bx = ARTICLE_BAR_X0;
        var cx = bx + 3;
        g.box(bx, ARTICLE_Y0, x1, ARTICLE_Y1, p.d1(), null);
        var trackTop = ARTICLE_Y0 + 9;
        var track = ARTICLE_Y1 - 9 - trackTop;
        var total = lines.isEmpty() ? view : lines.get(lines.size() - 1).top() + lines.get(lines.size() - 1).height();
        var length = articleMaxTop == 0 ? track : Math.max(8, track * view / Math.max(view, total));
        var thumbTop = articleMaxTop == 0 ? trackTop : trackTop + (track - length) * articleTop / articleMaxTop;
        g.fillRect(cx - 1, thumbTop, cx + 1, thumbTop + length - 1, p.mid());
        g.triangleUp(cx, ARTICLE_Y0 + 6, p.hi());
        g.triangleDown(cx, ARTICLE_Y1 - 6, p.hi());
    }

    private void scrollArticle(int step) {
        articleTop = Math.max(0, Math.min(articleTop + step, articleMaxTop));
    }

    private void drawOverview(FactionHubPalette p, FactionHubView.Overview o) {
        var g = painter;
        var x0 = 138;
        var x1 = 338;
        var w = x1 - x0;
        g.fillRect(x0, 33, x1, H - 6, p.bg());
        g.box(x0, 33, x1, 49, p.mid(), null);
        g.text(x0 + 6, 38, o.title(), p.hi(), 1, 0);
        var y = 55;
        g.text(x0 + 2, y, o.rankLabel(), p.mid(), 1, 0);
        g.text(x1 - 2 - g.tw(o.rank()), y, o.rank(), p.hi(), 1, 0);
        y += 11;
        var seg = (w - 4) / o.segments();

        for (var i = 0; i < o.segments(); i++) {
            var sx = x0 + 2 + i * seg;
            var on = i < o.filled();
            g.box(sx, y, sx + seg - 2, y + 6, on ? p.mid() : p.d1(), on ? p.mid() : p.bg());
        }

        y += 12;

        for (var stat : o.stats()) {
            g.text(x0 + 2, y, stat.label(), p.mid(), 1, 0);
            g.text(x1 - 2 - g.tw(stat.value()), y, stat.value(), p.hi(), 1, 0);
            y += 10;
        }

        y += 2;
        g.line(x0, y, x1, y, p.d1());
        y += 5;
        var hunt = o.hunt();

        if (hunt == null) {
            for (var l : g.wrap(o.text(), w - 6)) {
                g.text(x0 + 3, y, l, p.hi(), 1, 0);
                y += 9;
            }

            return;
        }

        g.box(x0, y, x1, H - 8, p.mid(), null);
        g.text(x0 + 5, y + 5, hunt.title(), p.hi(), 1, 0);
        g.text(x1 - 5 - g.tw(hunt.state()), y + 5, hunt.state(), p.mid(), 1, 0);
        g.line(x0, y + 16, x1, y + 16, p.d1());
        y += 21;

        for (var l : g.wrap(hunt.text(), w - 12)) {
            g.text(x0 + 5, y, l, p.hi(), 1, 0);
            y += 9;
        }

        y += 4;
        g.text(x0 + 5, y, hunt.needTitle(), p.mid(), 1, 0);
        y += 10;

        for (var need : hunt.needs()) {
            var col = need.done() ? p.hi() : p.mid();
            g.box(x0 + 6, y, x0 + 12, y + 6, col, p.bg());

            if (need.done()) {
                g.fillRect(x0 + 8, y + 2, x0 + 10, y + 4, p.hi());
            }

            g.text(x0 + 17, y, need.label(), col, 1, 0);
            g.text(x1 - 5 - g.tw(need.value()), y, need.value(), col, 1, 0);
            y += 10;
        }

        y += 3;
        huntButtons.clear();
        var live = hunt.onButton() != null;

        for (var label : hunt.buttons()) {
            var bw = g.tw(label) + 16;
            var bx = (x0 + x1) / 2 - bw / 2;
            g.box(bx, y, bx + bw, y + 13, live ? p.mid() : p.d1(), p.bg());
            g.ctext((x0 + x1) / 2 + 1, y + 3, label, live ? p.hi() : p.d1());
            huntButtons.add(new int[] { bx, y, bx + bw, y + 13 });
            y += 16;
        }
    }

    /** Where the hunt box's buttons were last drawn, for clicks. */
    private final List<int[]> huntButtons = new java.util.ArrayList<>();

    /** The right-hand panel: the name bar, the info, and the buttons at the bottom. */
    private void drawPanel(
        FactionHubPalette p,
        String name,
        List<FactionHubInfo> info,
        List<String> buttons,
        int selected,
        net.minecraft.world.item.@Nullable ItemStack preview
    ) {
        var g = painter;
        g.box(RX0, 33, RX1, 49, p.mid(), null);

        for (var k = 35; k < 48; k += 2) {
            g.line(RX0 + 2, k, RX0 + 9, k, p.hi());
        }

        g.text(RX0 + 13, 38, name, p.hi(), 1, 0);
        var y = 54;

        if (preview != null) {
            g.box(RX0, y, RX1, y + 44, p.d1(), p.bg());
            g.item(preview, (RX0 + RX1) / 2 - 16, y + 6);
            y += 48;
        }

        // The text stops above the buttons and scrolls with the mouse wheel when it is longer, so it never draws
        // through the button frame or past the page.
        var lines = new ArrayList<PanelLine>();

        for (var part : info) {
            if (part instanceof FactionHubInfo.Paragraph paragraph) {
                for (var l : g.wrap(paragraph.text(), RX1 - RX0 - 2)) {
                    lines.add(new PanelLine(l, 1, p.hi(), false, 9));
                }

                lines.add(new PanelLine(null, 0, 0, false, 6));
            } else if (part instanceof FactionHubInfo.Section section) {
                for (var l : g.wrap(section.title(), RX1 - RX0 - 2)) {
                    lines.add(new PanelLine(l, 1, p.mid(), false, 9));
                }

                for (var item : section.items()) {
                    var first = true;

                    for (var l : g.wrap(item, RX1 - RX0 - 11)) {
                        lines.add(new PanelLine(l, 10, p.hi(), first, 9));
                        first = false;
                    }
                }

                lines.add(new PanelLine("", 0, 0, false, 2));
            }
        }

        var by = H - 6 - buttons.size() * 16;
        var limit = buttons.isEmpty() ? H - 6 : by - 5;

        if (!java.util.Objects.equals(name, panelSeenName) || !info.equals(panelSeenInfo)) {
            panelSeenName = name;
            panelSeenInfo = info;
            panelTop = 0;
        }

        // The furthest the panel can scroll: the first line from which everything left still fits.
        var room = limit - y;
        var used = 0;
        panelMaxTop = lines.size();

        while (panelMaxTop > 0 && used + lines.get(panelMaxTop - 1).height() <= room) {
            panelMaxTop--;
            used += lines.get(panelMaxTop).height();
        }

        panelTop = Math.max(0, Math.min(panelTop, panelMaxTop));
        var top = y;

        for (var i = panelTop; i < lines.size() && y + lines.get(i).height() <= limit; i++) {
            var line = lines.get(i);

            if (line.text() == null) {
                g.line(RX0, y + 2, RX1, y + 2, p.d1());
            } else if (!line.text().isEmpty()) {
                if (line.bullet()) {
                    g.fillRect(RX0 + 4, y + 2, RX0 + 6, y + 4, p.mid());
                }

                g.text(RX0 + line.indent(), y, line.text(), line.color(), 1, 0);
            }

            y += line.height();
        }

        if (panelTop > 0) {
            g.triangleUp(RX1 - 4, top + 3, p.hi());
        }

        if (panelTop < panelMaxTop) {
            g.triangleDown(RX1 - 4, limit - 4, p.hi());
        }

        if (!buttons.isEmpty()) {
            g.box(RX0, by - 3, RX1, H - 4, p.mid(), null);
        }

        for (var i = 0; i < buttons.size(); i++) {
            g.button(p, RX0 + 3, by + i * 16, RX1 - 3, by + i * 16 + 13, buttons.get(i), i == selected, false, true);
        }
    }

    /** One row of the info panel: text (null for a divider, empty for a gap), its indent, colour and height. */
    private record PanelLine(
        @Nullable String text,
        int indent,
        int color,
        boolean bullet,
        int height
    ) {}

    // ------------------------------------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int mouseButton) {
        if (mouseButton != 0) {
            return super.mouseClicked(mouseX, mouseY, mouseButton);
        }

        var x = (int) Math.floor((mouseX - originX) / scale);
        var y = (int) Math.floor((mouseY - originY) / scale);

        for (var i = 0; i < FactionHubSlot.values().length; i++) {
            if (in(x, y, 4, 143 + i * 18, 128, 143 + i * 18 + 14)) {
                click();
                select(FactionHubSlot.values()[i]);
                return true;
            }
        }

        var module = FactionHub.module(slot);

        if (module == null) {
            return super.mouseClicked(mouseX, mouseY, mouseButton);
        }

        var tabs = module.tabs().size();
        var twd = (456 - 150) / tabs;

        for (var i = 0; i < tabs; i++) {
            if (in(x, y, 150 + i * twd, 7, 150 + (i + 1) * twd, 21)) {
                click();
                setTab(i);
                return true;
            }
        }

        if (in(x, y, 134, 7, 146, 21)) {
            click();
            setTab((tab + tabs - 1) % tabs);
            return true;
        }

        if (in(x, y, 460, 7, 472, 21)) {
            click();
            setTab((tab + 1) % tabs);
            return true;
        }

        var entries = module.entries();

        for (var row = 0; row < LIST_ROWS && listTop + row < entries.size(); row++) {
            if (in(x, y, 4, 33 + row * 15, 120, 33 + row * 15 + 12)) {
                click();
                setEntry(module, listTop + row);
                return true;
            }
        }

        if (in(x, y, 123, 33, 129, 41)) {
            scrollList(module, -1);
            return true;
        }

        if (in(x, y, 123, 112, 129, 120)) {
            scrollList(module, 1);
            return true;
        }

        var view = module.view(tab, entry, button);

        if (view instanceof FactionHubView.Shop shop) {
            return shopClick(shop, x, y) || super.mouseClicked(mouseX, mouseY, mouseButton);
        }

        if (view instanceof FactionHubView.Overview overview && overview.hunt() != null && overview.hunt().onButton() != null) {
            for (var i = 0; i < huntButtons.size(); i++) {
                var b = huntButtons.get(i);

                if (in(x, y, b[0], b[1], b[2], b[3])) {
                    click();
                    overview.hunt().onButton().accept(i);
                    return true;
                }
            }
        }

        if (view instanceof FactionHubView.Article) {
            if (in(x, y, ARTICLE_BAR_X0, ARTICLE_Y0, ARTICLE_X1, ARTICLE_Y0 + 8)) {
                click();
                scrollArticle(-1);
                return true;
            }

            if (in(x, y, ARTICLE_BAR_X0, ARTICLE_Y1 - 8, ARTICLE_X1, ARTICLE_Y1)) {
                click();
                scrollArticle(1);
                return true;
            }
        }

        if (view instanceof FactionHubView.Cards) {
            if (in(x, y, 137, 33, 149, 47) && entry > 0) {
                click();
                setEntry(module, entry - 1);
                return true;
            }

            if (in(x, y, 327, 33, 339, 47) && entry < entries.size() - 1) {
                click();
                setEntry(module, entry + 1);
                return true;
            }

            for (var i = 0; i < 3 && cardFirst + i < entries.size(); i++) {
                if (in(x, y, 138 + i * 67, CARD_Y, 138 + i * 67 + CARD_W, CARD_Y + CARD_H)) {
                    click();
                    setEntry(module, cardFirst + i);
                    return true;
                }
            }
        }

        var buttons = view instanceof FactionHubView.Wip wip && wip.panel() != null ? wip.panel().buttons() : module.buttons();
        var by = H - 6 - buttons.size() * 16;

        for (var i = 0; i < buttons.size(); i++) {
            if (in(x, y, RX0 + 3, by + i * 16, RX1 - 3, by + i * 16 + 13)) {
                click();
                button = button == i ? -1 : i;
                articleTop = 0;
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        var module = FactionHub.module(slot);
        var x = (mouseX - originX) / scale;

        if (module != null && x < 132) {
            scrollList(module, scrollY > 0 ? -1 : 1);
            return true;
        }

        // The wheel over the info panel scrolls its text a line at a time.
        if (x >= RX0 && x <= RX1 && panelMaxTop > 0) {
            panelTop = Math.max(0, Math.min(panelMaxTop, panelTop + (scrollY > 0 ? -1 : 1)));
            return true;
        }

        // The wheel over the middle scrolls an article three lines at a time.
        if (module != null && x >= 134 && x <= 342 && module.view(tab, entry, button) instanceof FactionHubView.Article) {
            scrollArticle(scrollY > 0 ? -3 : 3);
            return true;
        }

        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        var module = FactionHub.module(slot);

        if (module != null && (keyCode == KEY_Q || keyCode == KEY_E)) {
            var tabs = module.tabs().size();
            click();
            setTab(keyCode == KEY_Q ? (tab + tabs - 1) % tabs : (tab + 1) % tabs);
            return true;
        }

        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private boolean shopClick(FactionHubView.Shop shop, int x, int y) {
        var cx = 138;

        for (var i = 0; i < shop.categories().size(); i++) {
            var w = painter.tw(shop.categories().get(i)) + 10;

            if (in(x, y, cx, 53, cx + w, 66)) {
                click();
                shop.handler().category(i);
                return true;
            }

            cx += w + 3;
        }

        for (var i = 0; i < shop.items().size() && i < shop.perPage(); i++) {
            var c = shop.card(i);

            if (in(x, y, c[0], c[1], c[0] + c[2], c[1] + c[3])) {
                click();
                shop.handler().select(i);
                return true;
            }
        }

        if (in(x, y, 190, 214, 202, 228)) {
            click();
            shop.handler().page(-1);
            return true;
        }

        if (in(x, y, 274, 214, 286, 228)) {
            click();
            shop.handler().page(1);
            return true;
        }

        var buttons = shop.panel().buttons();
        var by = H - 6 - buttons.size() * 16;

        for (var i = 0; i < buttons.size(); i++) {
            if (in(x, y, RX0 + 3, by + i * 16, RX1 - 3, by + i * 16 + 13)) {
                click();
                shop.handler().action(i);
                return true;
            }
        }

        return false;
    }

    private void setTab(int tab) {
        this.tab = tab;
        button = -1;
        articleTop = 0;
    }

    private void setEntry(FactionHubModule module, int index) {
        entry = index;
        button = -1;
        articleTop = 0;
        follow(module);
    }

    /** Keeps the selected entry in view in both the list and the three cards. */
    private void follow(FactionHubModule module) {
        var size = module.entries().size();

        if (entry < listTop) {
            listTop = entry;
        } else if (entry >= listTop + LIST_ROWS) {
            listTop = entry - LIST_ROWS + 1;
        }

        if (entry < cardFirst) {
            cardFirst = entry;
        } else if (entry >= cardFirst + 3) {
            cardFirst = entry - 2;
        }

        cardFirst = Math.max(0, Math.min(cardFirst, Math.max(0, size - 3)));
    }

    private void scrollList(FactionHubModule module, int step) {
        listTop = Math.max(0, Math.min(listTop + step, Math.max(0, module.entries().size() - LIST_ROWS)));
    }

    private static boolean in(int x, int y, int x0, int y0, int x1, int y1) {
        return x >= x0 && x <= x1 && y >= y0 && y <= y1;
    }

    private void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    // ------------------------------------------------------------------------------------------------ painter

    /**
     * The mockup's drawing primitives, in hub units with inclusive coordinates. Public so a module's emblem can use the
     * same pen.
     */
    public final class Painter {

        GuiGraphics graphics;

        private Font font() {
            return FactionHubScreen.this.font;
        }

        /** {@return the mockup's text width: each glyph's width plus a 1-pixel gap, without the last gap} */
        public int tw(String s) {
            return s.isEmpty() ? 0 : font().width(s) - 1;
        }

        public void fillRect(int x0, int y0, int x1, int y1, int color) {
            graphics.fill(x0, y0, x1 + 1, y1 + 1, color);
        }

        public void pixel(int x, int y, int color) {
            graphics.fill(x, y, x + 1, y + 1, color);
        }

        /** A horizontal or vertical line (the mockup draws no others), ends included. */
        public void line(int x0, int y0, int x1, int y1, int color) {
            fillRect(Math.min(x0, x1), Math.min(y0, y1), Math.max(x0, x1), Math.max(y0, y1), color);
        }

        public void box(int x0, int y0, int x1, int y1, int outline, @Nullable Integer fill) {
            if (fill != null) {
                fillRect(x0, y0, x1, y1, fill);
            }

            line(x0, y0, x1, y0, outline);
            line(x0, y1, x1, y1, outline);
            line(x0, y0, x0, y1, outline);
            line(x1, y0, x1, y1, outline);
        }

        /**
         * The vanilla font at {@code scale}. With {@code stripe} above 1, every stripe-th pixel row of the scaled
         * glyphs is cleared back to the background - the mockup's scan-line banner (the text always sits on the
         * background there).
         */
        public void text(int x, int y, String s, int color, int scale, int stripe) {
            if (scale == 1) {
                graphics.drawString(font(), s, x, y, color, false);
                return;
            }

            var pose = graphics.pose();
            pose.pushPose();
            pose.translate(x, y, 0.0F);
            pose.scale(scale, scale, 1.0F);
            graphics.drawString(font(), s, 0, 0, color, false);
            pose.popPose();

            if (stripe > 1) {
                var bg = FactionHubScreen.this.slot.palette().bg();
                var width = tw(s) * scale;

                for (var row = stripe - 1; row < 8 * scale; row += stripe) {
                    line(x, y + row, x + width, y + row, bg);
                }
            }
        }

        public void ctext(int cx, int y, String s, int color) {
            text(cx - tw(s) / 2, y, s, color, 1, 0);
        }

        public void button(FactionHubPalette p, int x0, int y0, int x1, int y1, String label, boolean sel, boolean center, boolean play) {
            box(x0, y0, x1, y1, sel ? p.hi() : p.d1(), sel ? p.mid() : p.bg());

            if (sel) {
                line(x0 + 1, y0 + 1, x1 - 1, y0 + 1, p.hi());
            }

            var tx = x0 + 5;

            if (play) {
                var cy = (y0 + y1) / 2;

                for (var i = 0; i < 4; i++) {
                    line(x0 + 5 + i, cy - 3 + i, x0 + 5 + i, cy + 3 - i, p.hi());
                }

                tx = x0 + 14;
            }

            var color = sel ? p.bg() : p.hi();

            if (center) {
                ctext((x0 + x1) / 2 + 1, (y0 + y1) / 2 - 3, label, color);
            } else {
                text(tx, (y0 + y1) / 2 - 3, label, color, 1, 0);
            }
        }

        public void arrow(FactionHubPalette p, int x, int y, int direction) {
            box(x, y, x + 12, y + 14, p.hi(), p.bg());

            for (var i = 0; i < 4; i++) {
                var xx = direction < 0 ? x + 4 + i : x + 8 - i;
                var xx2 = xx + (direction < 0 ? 1 : -1);
                pixel(xx, y + 7 - i, p.hi());
                pixel(xx, y + 7 + i, p.hi());
                pixel(xx2, y + 7 - i, p.hi());
                pixel(xx2, y + 7 + i, p.hi());
            }
        }

        void triangleUp(int cx, int base, int color) {
            pixel(cx, base - 3, color);
            line(cx - 1, base - 2, cx + 1, base - 2, color);
            line(cx - 1, base - 1, cx + 1, base - 1, color);
            line(cx - 2, base, cx + 2, base, color);
        }

        void triangleDown(int cx, int top, int color) {
            line(cx - 2, top, cx + 2, top, color);
            line(cx - 1, top + 1, cx + 1, top + 1, color);
            line(cx - 1, top + 2, cx + 1, top + 2, color);
            pixel(cx, top + 3, color);
        }

        /** The member mark in the list: a small diamond, its left point at (x, y + 2). */
        void diamond(int x, int y, int color) {
            pixel(x, y + 2, color);
            line(x + 1, y + 1, x + 1, y + 3, color);
            line(x + 2, y, x + 2, y + 4, color);
            line(x + 3, y + 1, x + 3, y + 3, color);
            pixel(x + 4, y + 2, color);
        }

        /** Six rows of diagonal hazard stripes from x0 to x1 (exclusive), as the WIP box's top and bottom. */
        void hazard(int x0, int x1, int y, int color) {
            for (var xx = x0; xx < x1; xx++) {
                for (var k = 0; k < 6; k++) {
                    if (((xx + k) / 6) % 2 == 0) {
                        pixel(xx, y + k, color);
                    }
                }
            }
        }

        /** An item drawn at twice its size (32x32 hub units), as the mockup's shop icons. */
        public void item(net.minecraft.world.item.ItemStack stack, int x, int y) {
            if (stack == null || stack.isEmpty()) {
                return;
            }

            var pose = graphics.pose();
            pose.pushPose();
            pose.translate(x, y, 0.0F);
            pose.scale(2.0F, 2.0F, 1.0F);
            graphics.renderItem(stack, 0, 0);
            pose.popPose();
        }

        /** A white-mask picture tinted one colour, one texel to a hub unit. */
        public void tinted(ResourceLocation texture, int x, int y, int width, int height, int color) {
            RenderSystem.enableBlend();
            graphics.setColor((color >> 16 & 0xFF) / 255.0F, (color >> 8 & 0xFF) / 255.0F, (color & 0xFF) / 255.0F, 1.0F);
            graphics.blit(texture, x, y, 0, 0, width, height, width, height);
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
        }

        /** The dotted placeholder frame with a label, for an emblem not made yet. */
        public void emblemSlot(FactionHubPalette p, int cx, int cy, String label) {
            var s = 20;
            var x0 = cx - s;
            var y0 = cy - s;

            for (var y = y0; y <= y0 + 2 * s; y++) {
                for (var x = x0; x <= x0 + 2 * s; x++) {
                    if ((x + y) % 6 == 0) {
                        pixel(x, y, p.d1());
                    }
                }
            }

            box(x0, y0, x0 + 2 * s, y0 + 2 * s, p.d1(), null);

            for (var corner : new int[][] { { x0, y0 }, { x0 + 2 * s, y0 }, { x0, y0 + 2 * s }, { x0 + 2 * s, y0 + 2 * s } }) {
                fillRect(corner[0] - 1, corner[1] - 1, corner[0] + 1, corner[1] + 1, p.mid());
            }

            var w = tw(label) / 2 + 3;
            fillRect(cx - w, cy - 6, cx + w, cy + 6, p.bg());
            ctext(cx + 1, cy - 3, label, p.hi());
        }

        /** The mockup's word wrap: as many words as fit on each line. */
        public List<String> wrap(String s, int maxWidth) {
            var out = new ArrayList<String>();
            var current = "";

            for (var word : s.split(" ")) {
                var trial = (current + " " + word).trim();

                if (tw(trial) <= maxWidth) {
                    current = trial;
                } else {
                    if (!current.isEmpty()) {
                        out.add(current);
                    }

                    current = word;
                }
            }

            if (!current.isEmpty()) {
                out.add(current);
            }

            return out;
        }
    }
}
