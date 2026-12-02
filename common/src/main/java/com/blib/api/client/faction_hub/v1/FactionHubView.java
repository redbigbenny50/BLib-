package com.blib.api.client.faction_hub.v1;

import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Nov 29 - what the middle of the page shows, and optionally a different right-hand panel.
 */
public sealed interface FactionHubView {

    /** The cards, three at a time, with the banner under them. */
    record Cards() implements FactionHubView {}

    /** The work-in-progress box (caution sign, hazard stripes), with the banner. The first line is bright. */
    record Wip(
        List<String> lines,
        @Nullable Panel panel
    ) implements FactionHubView {}

    /** An overview: a rank bar, stats, then a paragraph or a hunt box. */
    record Overview(
        String title,
        String rankLabel,
        String rank,
        int segments,
        int filled,
        List<Stat> stats,
        String text,
        @Nullable Hunt hunt
    ) implements FactionHubView {}

    record Stat(
        String label,
        String value
    ) {}

    /**
     * Dec 1 - a page of text that scrolls a line at a time (the clan history): a title box, then headings, paragraphs
     * and label/value rows. The mouse wheel over the middle, or the scroll bar's arrows, move it.
     */
    record Article(
        String title,
        List<ArticleBlock> blocks
    ) implements FactionHubView {}

    /** One part of an {@link Article}. */
    sealed interface ArticleBlock permits Heading, Paragraph, Row {}

    /** A dim heading with a rule under it. */
    record Heading(String text) implements ArticleBlock {}

    /** Bright text, wrapped to the page. */
    record Paragraph(String text) implements ArticleBlock {}

    /** A bright label on the left and its value on the right; the value is dim when {@code dim}. */
    record Row(
        String label,
        String value,
        boolean dim
    ) implements ArticleBlock {}

    /** The clan overview's hunt box, locked layout: what is needed, and a greyed button. */
    /**
     * The overview's hunt box. Its buttons stack under the needs; with no handler they are drawn dim and do nothing.
     *
     * @param onButton called with the pressed button's index, or null for dim buttons
     */
    record Hunt(
        String title,
        String state,
        String text,
        String needTitle,
        List<Need> needs,
        List<String> buttons,
        java.util.function.@Nullable IntConsumer onButton
    ) {

        /** One dim button (the mockup's LOCKED / COMING SOON). */
        public Hunt(String title, String state, String text, String needTitle, List<Need> needs, String button) {
            this(title, state, text, needTitle, needs, List.of(button), null);
        }
    }

    record Need(
        boolean done,
        String label,
        String value
    ) {}

    /** A right-hand panel that replaces the selected entry's (a market, special hunts). No buttons when empty. */
    record Panel(
        String name,
        List<FactionHubInfo> info,
        List<String> buttons
    ) {}

    /**
     * A shop page (the mockup's HONOR EXCHANGE): a header with a counter, category tabs, a grid of eight item cards
     * with a pager, and the right panel for the selected card. The module keeps the shop's state; clicks come back
     * through {@link ShopHandler}.
     *
     * @param selected the selected card on this page, or -1
     */
    record Shop(
        String title,
        String counter,
        List<String> categories,
        int category,
        List<ShopItem> items,
        int page,
        int pages,
        int selected,
        Panel panel,
        @Nullable net.minecraft.world.item.ItemStack preview,
        ShopHandler handler,
        int columns
    ) implements FactionHubView {

        /** The mockup's shop: four columns of 49x62 cards, eight to a page. */
        public Shop(
            String title,
            String counter,
            List<String> categories,
            int category,
            List<ShopItem> items,
            int page,
            int pages,
            int selected,
            Panel panel,
            @Nullable net.minecraft.world.item.ItemStack preview,
            ShopHandler handler
        ) {
            this(title, counter, categories, category, items, page, pages, selected, panel, preview, handler, 4);
        }

        /**
         * {@return x, y, width and height of card {@code i}} - four columns of 49x62 (the mockup), or three wider 65x70
         * columns for names too long for the narrow card (they wrap to two lines).
         */
        public int[] card(int i) {
            return columns == 3
                ? new int[] { 137 + (i % 3) * 67, 71 + (i / 3) * 73, 65, 70 }
                : new int[] { 137 + (i % 4) * 51, 71 + (i / 4) * 65, 49, 62 };
        }

        /** Cards on one page. */
        public int perPage() {
            return columns == 3 ? 6 : 8;
        }
    }

    /** One card: the item drawn twice size, its short name and its price line; dim when it cannot be bought. */
    record ShopItem(
        net.minecraft.world.item.ItemStack icon,
        String name,
        String price,
        boolean dim
    ) {}

    interface ShopHandler {

        void category(int index);

        void select(int index);

        void page(int delta);

        /** The panel's button {@code index} was pressed. */
        void action(int index);
    }

    FactionHubView CARDS = new Cards();

    static FactionHubView wip(String... lines) {
        return new Wip(List.of(lines), null);
    }
}
