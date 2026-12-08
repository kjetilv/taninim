package taninim.kudu;

import static java.util.Objects.requireNonNull;

import com.github.kjetilv.uplift.hash.Hash;
import com.github.kjetilv.uplift.hash.HashKind.K128;
import com.github.kjetilv.uplift.kernel.io.Range;

public record TrackRange(Track track, Range range, Hash<K128> token) {

    public TrackRange {
        requireNonNull(track, "track");
        requireNonNull(range, "range");
        requireNonNull(token, "token");
    }
}
