package taninim.kudu;

import static com.github.kjetilv.uplift.hash.HashKind.K128;

import module java.base;

import com.github.kjetilv.uplift.hash.Hash;
import taninim.auth.Authed;
import taninim.music.aural.Chunk;

public interface Kudu {
    Authed<byte[]> library(Hash<K128> token);

    Authed<AudioBytes> audioBytes(TrackRange trackRange);

    record Library(long size, InputStream stream) {}

    record AudioBytes(TrackRange trackRange, Chunk chunk, byte[] bytes) {}
}
