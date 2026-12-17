package io.github.lengsukq.opaldesk.daemon.util;

/** Independent teardown steps only. Never use for admission or to infer successful drain. */
public final class Cleanup {
    private Cleanup() {}

    public static void run(String resource, Runnable release) {
        try {
            release.run();
        } catch (RuntimeException | LinkageError failure) {
            System.err.println("OPALDESK_CLEANUP_FAILED resource=" + resource + " " + failure);
        }
    }
}
