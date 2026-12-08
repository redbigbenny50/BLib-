package com.blib.api.client.animation.v1.keyframe.data;

import java.util.Objects;

public abstract class KeyFrameData {

    private final double startTick;

    protected KeyFrameData(double startTick) {
        this.startTick = startTick;
    }

    public double getStartTick() {
        return this.startTick;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj)
            return true;

        if (obj == null || getClass() != obj.getClass())
            return false;

        // Compare by value, not by hash code: two different events with colliding hashes would count as one, and
        // one of them would never fire.
        var other = (KeyFrameData) obj;
        return Double.compare(this.startTick, other.startTick) == 0 && sameContent(other);
    }

    /**
     * Whether another keyframe of the same class carries the same content (sound, particle, instruction). Subclasses
     * that hold content override this; the start tick is already compared.
     *
     * @param other a keyframe of the same class
     * @return true when the contents match
     */
    protected boolean sameContent(KeyFrameData other) {
        return true;
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(this.startTick);
    }
}
