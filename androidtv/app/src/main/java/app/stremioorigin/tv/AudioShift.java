package app.stremioorigin.tv;

import android.content.Context;
import android.os.Handler;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.SonicAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ForwardingRenderer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RendererConfiguration;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;
import androidx.media3.exoplayer.metadata.MetadataOutput;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.SampleStream;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import java.nio.ByteBuffer;

/* The sound's way out, with two things done there for the sound of another file (VideoPlane.audioFrom, AudioFrom):
   - a change of its offset while it plays (liveUs): its times are moved here and the output started again, so the
     picture is never loaded again for it (the sound is the player's clock: the picture follows by itself);
   - another speed (rate, film time per second of its own; AudioFrom gives the samples their times by the same number):
     the decoded sound is said to be at "its rate / rate" and resampled back to its real rate, which plays it that much
     slower or faster with the times still true. Such a sound is never passed through: it has to be decoded.
   Nothing changes for a film's own sound (ext false). */
@OptIn(markerClass = UnstableApi.class)
final class AudioShift extends ForwardingAudioSink {
    static volatile boolean on;       /* another file's sound is loaded with the film */
    static volatile double rate = 1;
    static volatile long liveUs;
    private static volatile boolean ext; /* the track being played is the other file's (the player's thread) */
    /* the rate really played: the one a whole number of samples a second gives at 48 kHz, so both sides use the same */
    static double eff(double r) { if (r <= 0 || Math.abs(r - 1) < 1e-6) return 1; return 48000.0 / Math.round(48000 / r); }
    static boolean other(Format f) { return on && f != null && f.id != null && f.id.startsWith("1:"); } /* (MergingMediaSource names each source's tracks by its place) */

    private final SonicAudioProcessor sonic; private long applied; private boolean half;
    private AudioShift(AudioSink s, SonicAudioProcessor sonic) { super(s); this.sonic = sonic; }
    private static boolean pcm(Format f) { return MimeTypes.AUDIO_RAW.equals(f.sampleMimeType); }
    @Override public boolean supportsFormat(Format f) { return !(other(f) && rate != 1 && !pcm(f)) && super.supportsFormat(f); }
    @Override public int getFormatSupport(Format f) { return other(f) && rate != 1 && !pcm(f) ? SINK_FORMAT_UNSUPPORTED : super.getFormatSupport(f); }
    @Override public void configure(Format f, int size, int[] map) throws ConfigurationException {
        double r = ext && on ? rate : 1;
        if (r != 1 && pcm(f) && f.sampleRate > 0) { int said = (int) Math.round(f.sampleRate / r);
            MainActivity.log("[audio] the other file's sound at another speed: " + f.sampleRate + " Hz played as " + said + " Hz");
            sonic.setOutputSampleRateHz(f.sampleRate); f = f.buildUpon().setSampleRate(said).build(); }
        else sonic.setOutputSampleRateHz(SonicAudioProcessor.SAMPLE_RATE_NO_CHANGE);
        super.configure(f, size, map); }
    @Override public boolean handleBuffer(ByteBuffer b, long timeUs, int n) throws InitializationException, WriteException {
        long want = ext && on ? liveUs : 0;
        if (want != applied && !half) { applied = want; super.flush(); } /* (never in the middle of a buffer half written) */
        boolean done = super.handleBuffer(b, timeUs + applied, n); half = !done; return done; }
    @Override public void flush() { half = false; super.flush(); }
    @Override public void reset() { half = false; super.reset(); }

    /* the player's parts, with this way out for the sound and each sound renderer telling whose track it is given */
    static final class Factory extends DefaultRenderersFactory {
        Factory(Context c) { super(c); }
        @Override protected AudioSink buildAudioSink(Context c, boolean floatOut, boolean trackParams) {
            SonicAudioProcessor s = new SonicAudioProcessor();
            return new AudioShift(new DefaultAudioSink.Builder(c).setEnableFloatOutput(floatOut).setEnableAudioTrackPlaybackParams(trackParams)
                .setAudioProcessors(new AudioProcessor[] { s }).build(), s); }
        @Override public Renderer[] createRenderers(Handler h, VideoRendererEventListener v, AudioRendererEventListener a, TextOutput t, MetadataOutput m) {
            Renderer[] r = super.createRenderers(h, v, a, t, m);
            for (int i = 0; i < r.length; i++) if (r[i].getTrackType() == C.TRACK_TYPE_AUDIO) r[i] = new Seen(r[i]);
            return r; }
    }
    private static final class Seen extends ForwardingRenderer {
        Seen(Renderer r) { super(r); }
        private static void see(Format[] f) { ext = f != null && f.length > 0 && other(f[0]); }
        @Override public void enable(RendererConfiguration c, Format[] f, SampleStream s, long positionUs, boolean joining, boolean mayRenderStartOfStream, long startPositionUs, long offsetUs, MediaSource.MediaPeriodId id) throws ExoPlaybackException {
            see(f); super.enable(c, f, s, positionUs, joining, mayRenderStartOfStream, startPositionUs, offsetUs, id); }
        @Override public void replaceStream(Format[] f, SampleStream s, long startPositionUs, long offsetUs, MediaSource.MediaPeriodId id) throws ExoPlaybackException {
            see(f); super.replaceStream(f, s, startPositionUs, offsetUs, id); }
    }
}
