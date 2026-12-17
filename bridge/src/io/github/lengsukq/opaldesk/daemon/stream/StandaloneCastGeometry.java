package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;

/** Separates receiver requests (pre-supersample) from the actual VirtualDisplay geometry. */
final class StandaloneCastGeometry {
    final int width;
    final int height;
    final int dpi;

    StandaloneCastGeometry(int width, int height, int dpi) {
        this.width = width;
        this.height = height;
        this.dpi = dpi;
    }

    static StandaloneCastGeometry committed(ActiveRemoteSession s) {
        return new StandaloneCastGeometry(s.width, s.height, s.dpi);
    }

    static StandaloneCastGeometry resizeRequest(StandaloneCastGeometry requested,
            StandaloneCastGeometry committed, OpalCastProtocol.ResizeConfig cfg) {
        if (cfg.width <= 0 && cfg.height <= 0 && cfg.dpi <= 0) return null;
        StandaloneCastGeometry base = requested != null ? requested : committed;
        // Keep legacy behavior: geometry with DPI=0 is Auto, while a control-only frame
        // leaves both the original request and the actual Android geometry unchanged.
        return new StandaloneCastGeometry(cfg.width > 0 ? cfg.width : base.width,
                cfg.height > 0 ? cfg.height : base.height, cfg.dpi);
    }

    StandaloneCastGeometry limitedForRecovery(int maxLongEdge) {
        int longEdge = Math.max(width, height);
        if (longEdge <= maxLongEdge) return this;
        float ratio = (float) maxLongEdge / longEdge;
        int[] aligned = DisplayGeometryUtil.alignForEncoder(Math.round(width * ratio), Math.round(height * ratio), 8);
        // The encoder recovery can reduce pixel load, but should not independently
        // change the number of Android dp or scale the original request again.
        float appliedRatio = (float) Math.min(aligned[0], aligned[1]) / Math.min(width, height);
        return new StandaloneCastGeometry(aligned[0], aligned[1],
                DisplayGeometryUtil.clampDpi(Math.round(dpi * appliedRatio), aligned[0], aligned[1]));
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof StandaloneCastGeometry)) return false;
        StandaloneCastGeometry that = (StandaloneCastGeometry) other;
        return width == that.width && height == that.height && dpi == that.dpi;
    }

    @Override public int hashCode() { return (31 * width + height) * 31 + dpi; }

    @Override public String toString() { return width + "x" + height + "@" + dpi + "dpi"; }
}
