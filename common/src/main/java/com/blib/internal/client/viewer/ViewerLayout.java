package com.blib.internal.client.viewer;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The one layout every viewer uses for BLib pages, so JEI, REI and EMI look alike. */
public final class ViewerLayout {

    public static final int WIDTH = 160;

    public static final int NOTE_HEIGHT = 22;

    /** Spacing of the note lines; two fit above the slots. */
    public static final int NOTE_LINE_HEIGHT = 10;

    public static final int MAX_NOTE_LINES = 2;

    private static final String ELLIPSIS = "...";

    public static final int SLOT = 18;

    public static final int INPUT_COLUMNS = 3;

    public static final int OUTPUT_X = 86;

    public static final int OUTPUT_COLUMNS = 4;

    public static final int ARROW_X = 58;

    public static final int ROWS = 3;

    public static final int HEIGHT = NOTE_HEIGHT + ROWS * SLOT;

    public static final int MAX_INPUTS = INPUT_COLUMNS * ROWS;

    public static final int MAX_OUTPUTS = OUTPUT_COLUMNS * ROWS;

    private ViewerLayout() {}

    public static int inputX(int index) {
        return (index % INPUT_COLUMNS) * SLOT;
    }

    public static int inputY(int index) {
        return NOTE_HEIGHT + (index / INPUT_COLUMNS) * SLOT;
    }

    public static int outputX(int index) {
        return OUTPUT_X + (index % OUTPUT_COLUMNS) * SLOT;
    }

    public static int outputY(int index) {
        return NOTE_HEIGHT + (index / OUTPUT_COLUMNS) * SLOT;
    }

    public static int arrowY() {
        return NOTE_HEIGHT + 1;
    }

    /**
     * The page's notes wrapped to the page width, at most {@link #MAX_NOTE_LINES} lines at the normal font size. If
     * they don't all fit, the last line is cut with "..." so nothing runs past the page or vanishes silently.
     */
    public static List<Component> noteLines(Font font, List<Component> notes) {
        var wrapped = new ArrayList<FormattedText>();
        for (var note : notes) {
            wrapped.addAll(font.getSplitter().splitLines(note, WIDTH, Style.EMPTY));
        }

        var lines = new ArrayList<Component>();
        for (int i = 0; i < wrapped.size() && i < MAX_NOTE_LINES; i++) {
            var line = wrapped.get(i);
            if (i == MAX_NOTE_LINES - 1 && wrapped.size() > MAX_NOTE_LINES) {
                var room = Math.max(0, WIDTH - font.width(ELLIPSIS));
                line = FormattedText.composite(font.substrByWidth(line, room), FormattedText.of(ELLIPSIS));
            }
            lines.add(toComponent(line));
        }
        return lines;
    }

    private static Component toComponent(FormattedText text) {
        MutableComponent out = Component.empty();
        text.visit((style, part) -> {
            out.append(Component.literal(part).withStyle(style));
            return Optional.empty();
        }, Style.EMPTY);
        return out;
    }
}
