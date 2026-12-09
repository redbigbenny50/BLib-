package com.blib.api.common.mod.v1.model;

import org.jetbrains.annotations.Nullable;

public record Version(
    int major,
    int minor,
    int patch,
    @Nullable String suffix
) implements Comparable<Version> {

    public Version(int major, int minor, int patch) {
        this(major, minor, patch, null);
    }

    @Override
    public int compareTo(Version other) {
        if (major != other.major) {
            return Integer.compare(major, other.major);
        }

        if (minor != other.minor) {
            return Integer.compare(minor, other.minor);
        }

        if (patch != other.patch) {
            return Integer.compare(patch, other.patch);
        }

        // Release > pre-release
        if (suffix == null && other.suffix != null) {
            return 1;
        }

        if (suffix != null && other.suffix == null) {
            return -1;
        }

        if (suffix == null) {
            return 0;
        }

        // lexicographic comparison
        return suffix.compareTo(other.suffix);
    }

    /**
     * Parses {@code major.minor.patch}, with an optional {@code -suffix} and an optional {@code +build} tag.
     *
     * @throws IllegalArgumentException if the numeric part is not three dot-separated integers. Callers reading a
     *                                  version off another mod must catch this: other mods may version differently,
     *                                  and that must never bring the game down (the loader-service implementations
     *                                  fail soft to null).
     */
    public static Version parse(String input) {
        String versionPart;
        String suffix = null;

        // Strip build metadata ("1.8.7+mc1.21.1") first; SemVer gives it no ordering meaning. It goes before the '-'
        // split so "1.2.3-beta+build.5" gets the suffix "beta".
        var buildIndex = input.indexOf('+');

        if (buildIndex >= 0) {
            input = input.substring(0, buildIndex);
        }

        var suffixIndex = input.indexOf('-');

        if (suffixIndex >= 0) {
            versionPart = input.substring(0, suffixIndex);
            suffix = input.substring(suffixIndex + 1);
        } else {
            versionPart = input;
        }

        var parts = versionPart.split("\\.");

        if (parts.length != 3) {
            throw new IllegalArgumentException("Version must be in the format major.minor.patch");
        }

        var major = Integer.parseInt(parts[0]);
        var minor = Integer.parseInt(parts[1]);
        var patch = Integer.parseInt(parts[2]);

        return new Version(major, minor, patch, suffix);
    }
}
