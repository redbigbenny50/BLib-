package com.blib.api.client.render.v1.item;

/**
 * Which transform set a {@link BLibTunableItemTransforms} reads from. Mirrors the idle / blocking split that
 * {@link BLibGeoBoneItemRendererConfig} carries. {@link BLibItemTransformOverrides} keeps a separate override map for
 * each mode, so the held-but-idle pose and the actively-blocking pose are set independently.
 */
public enum BLibItemTransformMode {
    IDLE,
    BLOCKING
}
