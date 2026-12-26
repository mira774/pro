package app.divan;

import android.annotation.SuppressLint;
import android.media.*;
import android.media.projection.MediaProjection;
import android.os.*;
import java.nio.*;
import org.webrtc.audio.JavaAudioDeviceModule;

/** Подмешивает звук игры к микрофону прямо перед отправкой. Свой собственный звук (голос друга) не захватывает. */
final class GameSound implements JavaAudioDeviceModule.AudioBufferCallback {
    volatile boolean micOn; volatile MediaProjection projection;
    private AudioRecord rec; private boolean failed; private ByteBuffer tmp;

    @Override public synchronized long onBuffer(ByteBuffer buf, int format, int channels, int rate, int bytes, long timeNs) {
        if (format != AudioFormat.ENCODING_PCM_16BIT) return timeNs;
        ByteBuffer d = buf.duplicate().order(ByteOrder.nativeOrder()); d.clear(); ShortBuffer mic = d.asShortBuffer(); int n = bytes / 2;
        if (!micOn) for (int i = 0; i < n; i++) mic.put(i, (short) 0);
        if (rec == null && !failed && projection != null && Build.VERSION.SDK_INT >= 29) open(channels, rate, bytes);
        if (rec != null) {
            tmp.clear(); int got = rec.read(tmp, bytes, AudioRecord.READ_NON_BLOCKING); ShortBuffer g = tmp.asShortBuffer();
            for (int i = 0; i < got / 2; i++) mic.put(i, (short) Math.max(-32768, Math.min(32767, mic.get(i) + g.get(i))));
        }
        return timeNs;
    }
    @SuppressLint("MissingPermission") private void open(int channels, int rate, int bytes) {
        if (Build.VERSION.SDK_INT < 29) return;
        try {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .excludeUid(android.os.Process.myUid()).build();
            int ch = channels == 2 ? AudioFormat.CHANNEL_IN_STEREO : AudioFormat.CHANNEL_IN_MONO;
            rec = new AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg)
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(ch).build())
                .setBufferSizeInBytes(Math.max(bytes * 8, AudioRecord.getMinBufferSize(rate, ch, AudioFormat.ENCODING_PCM_16BIT))).build();
            rec.startRecording(); tmp = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
        } catch (RuntimeException e) { failed = true; if (rec != null) rec.release(); rec = null; }
    }
    synchronized void close() { projection = null; failed = true; if (rec != null) { try { rec.stop(); } catch (RuntimeException ignored) { } rec.release(); rec = null; } }
}
