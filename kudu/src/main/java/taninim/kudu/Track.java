package taninim.kudu;

import static com.github.kjetilv.uplift.hash.HashKind.K128;
import static java.util.Objects.requireNonNull;
import static taninim.util.ParseBits.tailString;

import module java.base;

import com.github.kjetilv.uplift.hash.Hash;
import com.github.kjetilv.uplift.hash.HashIo;

public record Track(Hash<K128> trackUUID, Format format) {
    public static Optional<Track> parse(String audioFile) {
        return format(audioFile).map(format -> {
            var endIndex = audioFile.length() - format.tail();
            var fileName = audioFile.substring(0, endIndex);
            return new Track(HashIo.from(fileName), format);
        });
    }

    public Track {
        requireNonNull(trackUUID, "trackUUID");
        requireNonNull(format, "format");
    }

    String file() {
        return trackUUID.asUuid() + "." + format.suffix();
    }

    private static Optional<Format> format(String audioId) {
        return tailString(audioId, K128.digestLength()).map(Track::lc).flatMap(Track::toFormat);
    }

    private static Optional<Format> toFormat(String tail) {
        return Arrays.stream(Format.values())
                .filter(format -> format.matches(tail))
                .findFirst();
    }

    private static String lc(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    public enum Format {
        FLAC,
        M4A;
        private final String suffix;

        Format() {
            this.suffix = lc(name());
        }

        public String suffix() {
            return suffix;
        }

        public boolean matches(String fileName) {
            return fileName.endsWith(suffix());
        }

        public int tail() {
            return name().length() + 1;
        }
    }
}
