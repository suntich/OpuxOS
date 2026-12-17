package io.github.lengsukq.opaldesk.daemon.geometry;

import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.AVC_LEVEL_42;
import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.AVC_LEVEL_51;
import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.AVC_LEVEL_52;
import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.AVC_PROFILE_HIGH;
import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.AVC_PROFILE_MAIN;
import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.HEVC_MAIN_TIER_LEVEL_41;
import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.HEVC_MAIN_TIER_LEVEL_5;
import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.HEVC_MAIN_TIER_LEVEL_51;
import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.HEVC_MAIN_TIER_MASK;
import static io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.HEVC_PROFILE_MAIN;

final class EncoderLevelPolicy {
    private EncoderLevelPolicy() {}

    static int[] selectPreferredProfileLevel(String mime, int[] profiles, int[] levels) {
        if (mime == null || profiles == null || levels == null || profiles.length == 0) {
            return new int[]{0, 0};
        }
        int count = Math.min(profiles.length, levels.length);
        if ("video/avc".equalsIgnoreCase(mime)) {
            int high = findCompatibleLevel(profiles, levels, count, AVC_PROFILE_HIGH, 0, AVC_LEVEL_52);
            if (high > 0) return new int[]{AVC_PROFILE_HIGH, high};
            int main = findCompatibleLevel(profiles, levels, count, AVC_PROFILE_MAIN, 0, AVC_LEVEL_52);
            if (main > 0) return new int[]{AVC_PROFILE_MAIN, main};
        } else if ("video/hevc".equalsIgnoreCase(mime)) {
            int main = findCompatibleLevel(
                    profiles, levels, count, HEVC_PROFILE_MAIN, HEVC_MAIN_TIER_MASK, HEVC_MAIN_TIER_LEVEL_51);
            if (main > 0) return new int[]{HEVC_PROFILE_MAIN, main};
        }
        return new int[]{0, 0};
    }

    static int findCompatibleLevel(
            int[] profiles, int[] levels, int count, int targetProfile, int allowedMask, int maxCap) {
        int bestWithinCap = 0;
        int smallestAboveCap = 0;
        for (int i = 0; i < count; i++) {
            int lvl = levels[i];
            if (profiles[i] != targetProfile || lvl <= 0) continue;
            if (allowedMask != 0 && ((lvl & allowedMask) != lvl || (lvl & (lvl - 1)) != 0)) continue;
            if (lvl <= maxCap) {
                if (lvl > bestWithinCap) bestWithinCap = lvl;
            } else if (smallestAboveCap == 0 || lvl < smallestAboveCap) {
                smallestAboveCap = lvl;
            }
        }
        return bestWithinCap > 0 ? bestWithinCap : smallestAboveCap;
    }

    static int resolveEncoderLevelForStream(
            String mime, int maxSupportedLevel, int width, int height, float fps) {
        if (maxSupportedLevel <= 0) return 0;
        long pixels = (long) Math.max(1, width) * Math.max(1, height);
        float safeFps = (Float.isFinite(fps) && fps > 0f) ? fps : 60f;
        double sampleRate = (double) pixels * (double) safeFps;
        int desired;
        if ("video/hevc".equalsIgnoreCase(mime)) {
            if (pixels <= 2_228_224L && sampleRate <= 135_000_000.0) {
                desired = HEVC_MAIN_TIER_LEVEL_41;
            } else if (pixels <= 4_194_304L && sampleRate <= 270_000_000.0) {
                desired = HEVC_MAIN_TIER_LEVEL_5;
            } else {
                desired = HEVC_MAIN_TIER_LEVEL_51;
            }
        } else if ("video/avc".equalsIgnoreCase(mime)) {
            if (pixels <= 2_228_224L && sampleRate <= 135_000_000.0) {
                desired = AVC_LEVEL_42;
            } else if (pixels <= 4_194_304L && sampleRate <= 270_000_000.0) {
                desired = AVC_LEVEL_51;
            } else {
                desired = AVC_LEVEL_52;
            }
        } else {
            return maxSupportedLevel;
        }
        return Math.min(maxSupportedLevel, desired);
    }

}
