package com.blib.api.client.faction_hub.v1;

import java.util.List;

/** Nov 29 - one part of the right-hand info panel: a wrapped paragraph, or a titled bullet list. */
public sealed interface FactionHubInfo {

    record Paragraph(String text) implements FactionHubInfo {}

    record Section(
        String title,
        List<String> items
    ) implements FactionHubInfo {}

    static FactionHubInfo text(String text) {
        return new Paragraph(text);
    }

    static FactionHubInfo section(String title, String... items) {
        return new Section(title, List.of(items));
    }
}
