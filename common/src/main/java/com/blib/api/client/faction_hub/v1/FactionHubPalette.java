package com.blib.api.client.faction_hub.v1;

/**
 * Nov 29 - the five shades a faction hub page is drawn in, darkest to brightest, as ARGB. Every page uses the same five
 * roles: {@code bg} the background, {@code d2} the dark grid and planet shade, {@code d1} quiet frames, {@code mid}
 * frames and labels, {@code hi} text and highlights.
 */
public record FactionHubPalette(
    int bg,
    int d2,
    int d1,
    int mid,
    int hi
) {

    /** [stated] the human page uses the mod's own MUTHUR terminal colours. */
    public static final FactionHubPalette HUMAN = of(0x052d06, 0x0b3a14, 0x0a6741, 0x07aa69, 0xd6efe2);

    public static final FactionHubPalette PREDATOR = of(0x100305, 0x2a070a, 0x5c0d12, 0xb81c22, 0xff3a3a);

    /** [stated] "a blue like the mods logo". */
    public static final FactionHubPalette ALIEN = of(0x03080f, 0x081a2c, 0x0e3a66, 0x1c7ac8, 0x58c0ff);

    /** [stated] "Grey white is perfect for prometheus". */
    public static final FactionHubPalette PROMETHEUS = of(0x090a0b, 0x1c1f22, 0x3c4248, 0x8a949c, 0xdfe6ea);

    public static FactionHubPalette of(int bg, int d2, int d1, int mid, int hi) {
        return new FactionHubPalette(0xFF000000 | bg, 0xFF000000 | d2, 0xFF000000 | d1, 0xFF000000 | mid, 0xFF000000 | hi);
    }
}
