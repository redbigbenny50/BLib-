package com.blib.api.client.faction_hub.v1;

import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Nov 29 - one faction, clan or cult: its row in the left list, its card and its info panel.
 *
 * @param cardLabel  the card's text, lines split by {@code \n}; empty for an emblem-only card
 * @param tightLabel the label sits just under a short emblem (the W-Y card before its emblem existed)
 */
public record FactionHubEntry(
    String name,
    String cardLabel,
    @Nullable FactionHubEmblem emblem,
    List<FactionHubInfo> info,
    boolean tightLabel
) {

    public FactionHubEntry(String name, String cardLabel, @Nullable FactionHubEmblem emblem, List<FactionHubInfo> info) {
        this(name, cardLabel, emblem, info, false);
    }
}
