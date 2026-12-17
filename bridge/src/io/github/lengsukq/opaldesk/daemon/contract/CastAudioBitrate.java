package io.github.lengsukq.opaldesk.daemon.contract;

/** AAC choices shared by persisted cast preferences and the audio encoder. */
public final class CastAudioBitrate {
    public static final int DEFAULT = 256_000;

    private CastAudioBitrate() {}

    public static int normalize(int bitrate) {
        return bitrate == 128_000 || bitrate == 320_000 ? bitrate : DEFAULT;
    }
}
