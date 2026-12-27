package app.stremioorigin.tv;

import android.net.Uri;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.DiscardingTrackOutput;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.ForwardingTrackOutput;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.SeekPoint;
import androidx.media3.extractor.SniffFailure;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.text.SubtitleParser;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/* The sound of another file under this film's picture (VideoPlane.audioFrom): the second file read by the app's own
   extractors, of which only the audio tracks are kept (its picture is thrown away as it is read, so it takes none of the
   player's buffer) and moved in time: film time = its own time x rate + offset. rate is 1 for the same cut at the same
   speed; another one when the second file is the film at another frame rate (25 against 23.976: AudioShift then plays
   its sound that much slower or faster). The same rule is applied to the samples, to the seek index and to the seeks
   alike, so the player only ever sees one file whose sound sits where the film needs it. */
@OptIn(markerClass = UnstableApi.class)
final class AudioFrom implements ExtractorsFactory {
    interface Info { void duration(long us); }
    private final ExtractorsFactory in; private final long off; private final double rate; private final Info info;
    AudioFrom(ExtractorsFactory in, long offUs, double rate, Info info) { this.in = in; this.off = offUs; this.rate = rate; this.info = info; }
    private long fwd(long t) { return (rate == 1 ? t : Math.round(t * rate)) + off; }                       /* its time -> the film's */
    private long inv(long t) { return Math.max(0, rate == 1 ? t - off : Math.round((t - off) / rate)); }    /* the film's -> its own */
    @Override public ExtractorsFactory experimentalSetTextTrackTranscodingEnabled(boolean on) { in.experimentalSetTextTrackTranscodingEnabled(on); return this; }
    @Override public ExtractorsFactory setSubtitleParserFactory(SubtitleParser.Factory f) { in.setSubtitleParserFactory(f); return this; }
    @Override public ExtractorsFactory experimentalSetCodecsToParseWithinGopSampleDependencies(int c) { in.experimentalSetCodecsToParseWithinGopSampleDependencies(c); return this; }
    @Override public Extractor[] createExtractors() { return wrap(in.createExtractors()); }
    @Override public Extractor[] createExtractors(Uri u, Map<String, List<String>> h) { return wrap(in.createExtractors(u, h)); }
    private Extractor[] wrap(Extractor[] a) { Extractor[] r = new Extractor[a.length]; for (int i = 0; i < a.length; i++) r[i] = new Ex(a[i]); return r; }

    private final class Ex implements Extractor {
        final Extractor x; Ex(Extractor x) { this.x = x; }
        @Override public boolean sniff(ExtractorInput i) throws IOException { return x.sniff(i); }
        @Override public List<SniffFailure> getSniffFailureDetails() { return x.getSniffFailureDetails(); }
        @Override public int read(ExtractorInput i, PositionHolder p) throws IOException { return x.read(i, p); }
        @Override public void seek(long position, long timeUs) { x.seek(position, position == 0 ? 0 : inv(timeUs)); }
        @Override public void release() { x.release(); }
        @Override public Extractor getUnderlyingImplementation() { return x.getUnderlyingImplementation(); }
        @Override public void init(final ExtractorOutput o) {
            x.init(new ExtractorOutput() {
                @Override public TrackOutput track(int id, int type) { return type == C.TRACK_TYPE_AUDIO ? new Moved(o.track(id, type)) : new DiscardingTrackOutput(); }
                @Override public void endTracks() { o.endTracks(); }
                @Override public void seekMap(SeekMap m) { info.duration(m.getDurationUs()); o.seekMap(off == 0 && rate == 1 ? m : new MovedMap(m)); }
            });
        }
    }
    private final class Moved extends ForwardingTrackOutput {
        Moved(TrackOutput t) { super(t); }
        @Override public void sampleMetadata(long t, int flags, int size, int offset, CryptoData c) { super.sampleMetadata(fwd(t), flags, size, offset, c); }
    }
    private final class MovedMap implements SeekMap {
        final SeekMap m; MovedMap(SeekMap m) { this.m = m; }
        @Override public boolean isSeekable() { return m.isSeekable(); }
        @Override public long getDurationUs() { long d = m.getDurationUs(); return d == C.TIME_UNSET ? d : Math.max(1, fwd(d)); }
        @Override public SeekPoints getSeekPoints(long t) { SeekPoints s = m.getSeekPoints(inv(t)); return new SeekPoints(mv(s.first), mv(s.second)); }
        private SeekPoint mv(SeekPoint p) { return new SeekPoint(Math.max(0, fwd(p.timeUs)), p.position); }
    }
}
