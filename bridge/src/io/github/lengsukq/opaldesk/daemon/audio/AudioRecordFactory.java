package io.github.lengsukq.opaldesk.daemon.audio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;

import java.lang.reflect.Method;
import java.util.List;

import static io.github.lengsukq.opaldesk.daemon.audio.AudioStreamCapturer.SAMPLE_RATE;
import static io.github.lengsukq.opaldesk.daemon.audio.AudioStreamCapturer.SPLIT_MATCH_USAGES;

final class AudioRecordFactory {
    private AudioRecordFactory() {}

    static AudioRecord buildSplitSinkRecord(AudioStreamCapturer self, Object policy, Object mix, AudioFormat recFmt, int bufSize) {
        // Primary: AudioRecord.Builder + setContext(shellCtx) + addr=<mixRegistration> (required on Android 16)
        try {
            String reg = (String) mix.getClass().getMethod("getRegistration").invoke(mix);
            if (reg != null && !reg.isEmpty()) {
                AudioAttributes.Builder ab = new AudioAttributes.Builder();
                AudioAttributes.Builder.class.getMethod("setInternalCapturePreset", int.class)
                        .invoke(ab, MediaRecorder.AudioSource.REMOTE_SUBMIX);
                AudioAttributes.Builder.class.getMethod("addTag", String.class)
                        .invoke(ab, RemoteMicInjector.formatMixAddressTag(reg));
                AudioRecord.Builder rb = new AudioRecord.Builder()
                        .setAudioFormat(recFmt)
                        .setBufferSizeInBytes(bufSize);
                AudioRecord.Builder.class.getMethod("setAudioAttributes", AudioAttributes.class)
                        .invoke(rb, ab.build());
                self.applyShellContext(rb);
                AudioRecord r = rb.build();
                if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                    return r;
                }
                r.release();
            }
        } catch (Throwable t) {
            System.err.println("OPALDESK_AUDIO_SPLIT_SINK_BUILDER_WARN: " + t.getMessage());
        }
        // Fallback: AudioPolicy.createAudioRecordSink(mix)
        try {
            AudioRecord r = (AudioRecord) policy.getClass()
                    .getMethod("createAudioRecordSink", mix.getClass()).invoke(policy, mix);
            if (r != null && r.getState() == AudioRecord.STATE_INITIALIZED) {
                return r;
            }
            if (r != null) r.release();
        } catch (Throwable t) {
            System.err.println("OPALDESK_AUDIO_SPLIT_SINK_FALLBACK_WARN: " + t.getMessage());
        }
        return null;
    }

    static Object buildSplitMixingRule(List<Integer> targetUids) throws ReflectiveOperationException {
        Class<?> ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> ruleBCls = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        int matchUsage = readStaticInt(ruleCls, "RULE_MATCH_ATTRIBUTE_USAGE", 1);
        int matchUid = readStaticInt(ruleCls, "RULE_MATCH_UID", 4);

        Object rb = ruleBCls.getConstructor().newInstance();
        Method addRule = ruleBCls.getMethod("addRule", AudioAttributes.class, int.class);
        for (int usage : SPLIT_MATCH_USAGES) {
            addRule.invoke(rb, new AudioAttributes.Builder().setUsage(usage).build(), matchUsage);
        }
        Method addMixRule = ruleBCls.getMethod("addMixRule", int.class, Object.class);
        for (Integer uid : targetUids) {
            addMixRule.invoke(rb, matchUid, uid);
        }
        return ruleBCls.getMethod("build").invoke(rb);
    }

    static void unregisterPolicyQuietly(AudioManager am, Object policy) {
        try {
            Class<?> polCls = Class.forName("android.media.audiopolicy.AudioPolicy");
            AudioManager.class.getMethod("unregisterAudioPolicy", polCls).invoke(am, policy);
        } catch (Throwable ignored) {
        }
    }

    static int readStaticInt(Class<?> cls, String fieldName, int fallback) {
        try {
            return cls.getField(fieldName).getInt(null);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    static AudioRecord createRemoteSubmixAudioRecord(AudioStreamCapturer self) {
        int minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            minBuf = 8192;
        }
        int bufSize = Math.max(minBuf * 2, 16_384);
        AudioFormat af = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();

        // Attempt 1: internal capture preset REMOTE_SUBMIX + shell Context;
        // Attempt 2: standard AudioRecord.Builder with REMOTE_SUBMIX + shell Context.
        AudioRecord rec = self.tryBuildAudioRecord(af, bufSize, true);
        if (rec != null) return rec;
        return self.tryBuildAudioRecord(af, bufSize, false);
    }

    static AudioRecord tryBuildAudioRecord(AudioStreamCapturer self, AudioFormat af, int bufSize, boolean useInternalPreset) {
        try {
            AudioRecord.Builder recB = new AudioRecord.Builder()
                    .setAudioFormat(af)
                    .setBufferSizeInBytes(bufSize);

            if (useInternalPreset) {
                Method setInternal;
                try {
                    setInternal = AudioAttributes.Builder.class.getMethod("setInternalCapturePreset", int.class);
                } catch (NoSuchMethodException ignored) {
                    return null;
                }
                AudioAttributes.Builder attrB = new AudioAttributes.Builder();
                setInternal.invoke(attrB, MediaRecorder.AudioSource.REMOTE_SUBMIX);
                try {
                    AudioRecord.Builder.class.getMethod("setAudioAttributes", AudioAttributes.class)
                            .invoke(recB, attrB.build());
                } catch (NoSuchMethodException ignored) {
                    recB.setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX);
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    recB.setPrivacySensitive(false);
                }
            } else {
                recB.setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX);
            }

            self.applyShellContext(recB);

            AudioRecord r = recB.build();
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                return r;
            }
            r.release();
        } catch (Throwable t) {
            System.err.println("OPALDESK_AUDIO_RECORD_ATTEMPT_WARN internalPreset="
                    + useInternalPreset + ": " + t.getMessage());
        }
        return null;
    }

    static void applyShellContext(AudioStreamCapturer self, AudioRecord.Builder recB) {
        if (self.ctx == null || Build.VERSION.SDK_INT < 31) return;
        try {
            AudioRecord.Builder.class.getMethod("setContext", Context.class).invoke(recB, self.ctx);
        } catch (NoSuchMethodException ignored) {
            // Optional hidden API.
        } catch (ReflectiveOperationException e) {
            System.err.println("OPALDESK_AUDIO_SET_CTX_WARN: " + e.getMessage());
        }
    }

}
