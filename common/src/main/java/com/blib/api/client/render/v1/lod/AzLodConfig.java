package com.blib.api.client.render.v1.lod;

/**
 * Distance-based LOD settings for Az entity rendering. Bone LOD hides bones deeper than {@code boneLodDepth} past
 * {@code boneLodDistance} blocks (depth 0 = root bones). Animation LOD updates animations only every
 * {@code animLodTickInterval} ticks past {@code animLodDistance}.
 */
public final class AzLodConfig {

    public static final AzLodConfig DISABLED = new AzLodConfig(
        Double.MAX_VALUE,
        Integer.MAX_VALUE,
        Double.MAX_VALUE,
        1
    );

    /**
     * Built-in preset: past 40 blocks hide bones deeper than depth 3; past 48 blocks animate every 2 ticks. Not applied
     * automatically; opt in with {@code AzEntityRendererConfig.Builder#withLodConfig}.
     */
    public static final AzLodConfig DEFAULT = builder()
        .boneLod(40, 3)
        .animLod(48, 2)
        .build();

    private final double boneLodDistanceSq;

    private final int boneLodDepth;

    private final double animLodDistanceSq;

    private final int animLodTickInterval;

    private AzLodConfig(
        double boneLodDistanceSq,
        int boneLodDepth,
        double animLodDistanceSq,
        int animLodTickInterval
    ) {
        this.boneLodDistanceSq = boneLodDistanceSq;
        this.boneLodDepth = boneLodDepth;
        this.animLodDistanceSq = animLodDistanceSq;
        this.animLodTickInterval = animLodTickInterval;
    }

    public double boneLodDistanceSq() {
        return boneLodDistanceSq;
    }

    public int boneLodDepth() {
        return boneLodDepth;
    }

    public double animLodDistanceSq() {
        return animLodDistanceSq;
    }

    public int animLodTickInterval() {
        return animLodTickInterval;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private double boneLodDistance = Double.MAX_VALUE;

        private int boneLodDepth = Integer.MAX_VALUE;

        private double animLodDistance = Double.MAX_VALUE;

        private int animLodTickInterval = 1;

        private Builder() {}

        /**
         * Beyond {@code distance} blocks, hide bones deeper than {@code maxDepth} in the hierarchy (tails, fingers).
         *
         * @param distance Distance in blocks at which bone LOD activates
         * @param maxDepth Max bone hierarchy depth to keep visible (0-indexed; 0 = root only)
         */
        public Builder boneLod(double distance, int maxDepth) {
            this.boneLodDistance = distance;
            this.boneLodDepth = maxDepth;
            return this;
        }

        /**
         * Past {@code distance} blocks, update the pose only every {@code tickInterval} ticks and hold it in between.
         * Animation time keeps advancing, so each update lands on the right frame.
         *
         * @param distance     Distance in blocks at which animation LOD activates
         * @param tickInterval Update every N ticks (minimum 1)
         */
        public Builder animLod(double distance, int tickInterval) {
            this.animLodDistance = distance;
            this.animLodTickInterval = Math.max(1, tickInterval);
            return this;
        }

        public AzLodConfig build() {
            return new AzLodConfig(
                boneLodDistance * boneLodDistance,
                boneLodDepth,
                animLodDistance * animLodDistance,
                animLodTickInterval
            );
        }
    }
}
