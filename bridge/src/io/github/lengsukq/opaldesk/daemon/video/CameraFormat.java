package io.github.lengsukq.opaldesk.daemon.video;

public final class CameraFormat {
    private CameraFormat() {}
    public static final String CAMERA_CODEC_MJPEG = "mjpeg";
    public static final int DEFAULT_CAMERA_WIDTH = 640;
    public static final int DEFAULT_CAMERA_HEIGHT = 480;
    public static final int DEFAULT_CAMERA_FPS = 15;
    public static final int MAX_CAMERA_FRAME_BYTES = 512 * 1024;

    public static boolean isValidJpegHeader(byte[] data) {
        return data != null && data.length >= 3
                && (data[0] & 0xFF) == 0xFF
                && (data[1] & 0xFF) == 0xD8
                && (data[2] & 0xFF) == 0xFF;
    }
}
