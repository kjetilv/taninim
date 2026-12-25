package taninim.kudu;

import static java.util.Objects.requireNonNull;

import module java.base;

import com.github.kjetilv.uplift.hash.Hash;
import com.github.kjetilv.uplift.hash.HashKind;
import taninim.auth.Authed;
import taninim.music.LeasesRegistry;
import taninim.music.aural.Chunk;
import taninim.music.medias.MediaLibrary;

public final class DefaultKudu implements Kudu {
    private final LeasesRegistry leasesRegistry;
    private final MediaLibrary mediaLibrary;
    private final int transferSize;
    private final InstantSource time;

    DefaultKudu(LeasesRegistry leasesRegistry, MediaLibrary mediaLibrary, int transferSize, InstantSource time) {
        this.leasesRegistry = leasesRegistry;
        this.mediaLibrary = mediaLibrary;
        this.transferSize = transferSize;
        this.time = time;
    }

    @Override
    public Authed<byte[]> library(Hash<HashKind.K128> token) {
        return libraryStream(token).map(Library::stream).map(DefaultKudu::readInputStream);
    }

    @Override
    public Authed<AudioBytes> audioBytes(TrackRange trackRange) {
        return leasesRegistry
                .active(trackRange.token())
                .filterOr(
                        leasesPath ->
                                leasesPath.leases().validFor(trackRange.track().trackUUID(), time.instant()),
                        () -> Authed.unauthorized("No lease for " + trackRange))
                .flatMap(_ -> chunk(trackRange, transferSize).flatMap(byteReader(trackRange)));
    }

    private Authed<Library> libraryStream(Hash<HashKind.K128> token) {
        return leasesRegistry
                .active(token)
                .flatMap(_ -> Authed.resolve(mediaLibrary
                        .fileSize("media.jsonl.gz")
                        .flatMap(size -> mediaLibrary.stream(null, "media.jsonl.gz")
                                .map(inputStream -> new Library(size, inputStream)))));
    }

    private Function<Chunk, Authed<AudioBytes>> byteReader(TrackRange trackRange) {
        return chunk -> Authed.resolve(
                        mediaLibrary.stream(chunk, trackRange.track().file()))
                .map(DefaultKudu::readInputStream)
                .map(bytes -> new AudioBytes(trackRange, chunk, bytes));
    }

    private Authed<Chunk> chunk(TrackRange trackRange, int transferSize) {
        return Authed.resolve(mediaLibrary.fileSize(trackRange.track().file()))
                .flatMap(fileSize -> Chunk.create(
                        trackRange.range().withLength(fileSize),
                        trackRange.track().format().suffix(),
                        transferSize));
    }

    private static byte[] readInputStream(InputStream stream) {
        requireNonNull(stream, "stream");
        try (var baos = new ByteArrayOutputStream()) {
            stream.transferTo(baos);
            return baos.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read" + stream, e);
        }
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[leasesRegistry:"
                + leasesRegistry + " mediaLibrary:"
                + mediaLibrary + " transferSize:"
                + transferSize + "]";
    }
}
