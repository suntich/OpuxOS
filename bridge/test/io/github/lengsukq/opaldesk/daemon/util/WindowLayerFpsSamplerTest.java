package io.github.lengsukq.opaldesk.daemon.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class WindowLayerFpsSamplerTest {
    @Test public void selectsOnlyTheExactTask() {
        assertEquals("Task=12#3", WindowLayerFpsSampler.selectLayer("Task=123#2\nTask=12#3", 12, "com.example"));
        assertNull(WindowLayerFpsSampler.selectLayer("Task=12#3\nTask=12#4", 12, "com.example"));
        assertNull(WindowLayerFpsSampler.selectLayer("SurfaceView com.example", 12, "com.example"));
    }

    @Test public void selectsGameLayerOnlyWhenTaskAssociationIsUnambiguous() {
        String layer = "SurfaceView[com.example/.Main](BLAST)#9";
        String listing = "ActivityRecord{123 u0 com.example/.Main t12}#4\n"
                + "com.example/.Main#5\n" + layer;
        assertEquals(layer, WindowLayerFpsSampler.selectLayer(listing, 12, "com.example"));
        assertNull(WindowLayerFpsSampler.selectLayer(listing
                + "\nActivityRecord{124 u10 com.example/.Main t13}#6", 12, "com.example"));
        assertNull(WindowLayerFpsSampler.selectLayer(listing + "\n" + layer + "duplicate", 12, "com.example"));
    }

    @Test public void ignoresForeignPackagesThatShareASuffixAndTaskLikePackageSegments() {
        String main = "com.foo/.Main#5";
        String foreign = "SurfaceView[other.com.foo/.Player](BLAST)#9";
        String listing = "ActivityRecord{123 u0 com.foo/.Main t12}#4\n" + main + "\n" + foreign;
        assertEquals(main, WindowLayerFpsSampler.selectLayer(listing, 12, "com.foo"));
        assertEquals(main, WindowLayerFpsSampler.selectLayer(listing
                + "\nActivityRecord{456 u0 other.com.foo/.Player t16}#7", 12, "com.foo"));
        assertNull(WindowLayerFpsSampler.selectLayer(
                "ActivityRecord{456 u0 other.com.foo/.Player t12}#7\n" + main, 12, "com.foo"));
        String taskLike = "ActivityRecord{456 u0 com.t12.foo/.Main t13}#7\ncom.t12.foo/.Main#8";
        assertNull(WindowLayerFpsSampler.selectLayer(taskLike, 12, "com.t12.foo"));
        assertEquals("com.t12.foo/.Main#8", WindowLayerFpsSampler.selectLayer(taskLike, 13, "com.t12.foo"));
    }

    @Test public void ignoresDuplicateAndInvalidTimestamps() {
        String rows = "16666666\n0 900000000 0\n0 900000000 0\n0 950000000 0\n0 1000000000 0\n0 9223372036854775807 0\n";
        assertEquals(20f, WindowLayerFpsSampler.parseLatency(rows, 1100000000L), 0.01f);
        assertEquals(-1f, WindowLayerFpsSampler.parseLatency(rows, 3000000000L), 0f);
        assertEquals(-1f, WindowLayerFpsSampler.parseLatency("16666666\n0 100 0", 200L), 0f);
    }
}
