package io.github.lengsukq.opaldesk.daemon.audio;

public final class MicrophoneFormat {
    private MicrophoneFormat() {}
    public static final String MIC_CODEC_PCM16 = "pcm16";
    public static final int DEFAULT_MIC_SAMPLE_RATE = 16_000;
    public static final int DEFAULT_MIC_CHANNELS = 1;
    public static final int MAX_MIC_FRAME_BYTES = 65_536;
}
