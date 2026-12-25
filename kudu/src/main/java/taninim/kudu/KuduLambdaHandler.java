package taninim.kudu;

import static com.github.kjetilv.uplift.hash.HashKind.K128;
import static java.util.Map.entry;

import module java.base;

import com.github.kjetilv.uplift.hash.Hash;
import com.github.kjetilv.uplift.hash.HashIo;
import com.github.kjetilv.uplift.lambda.LambdaHandlerSupport;
import com.github.kjetilv.uplift.lambda.LambdaPayload;
import com.github.kjetilv.uplift.lambda.LambdaResult;
import com.github.kjetilv.uplift.util.Range;
import taninim.auth.Authed;
import taninim.auth.Authed.Failed;
import taninim.auth.Authed.OK;

public final class KuduLambdaHandler extends LambdaHandlerSupport {
    private final Kudu kudu;

    public KuduLambdaHandler(Kudu kudu) {
        this.kudu = Objects.requireNonNull(kudu, "kudu");
    }

    @Override
    protected Optional<LambdaResult> lambdaResult(LambdaPayload payload) {
        var authed = payload.isPrefixed("get", "/audio/")
                ? handleAudio(payload, token(payload))
                : payload.isExactly("get", "/library.jsonl")
                        ? handleLibrary(token(payload))
                        : Authed.<LambdaResult>empty();
        return Optional.ofNullable(
                switch (authed) {
                    case OK(var authorized) -> authorized;
                    case Failed<?>(var reason) -> LambdaResult.status(401, reason);
                    case Authed.Empty<?> _ -> null;
                });
    }

    private Authed<LambdaResult> handleLibrary(Hash<K128> token) {
        return kudu.library(token).map(KuduLambdaHandler::zippedJsonResult);
    }

    private Authed<LambdaResult> handleAudio(LambdaPayload payload, Hash<K128> token) {
        return Authed.resolve(trackRange(payload, token))
                .flatMap(kudu::audioBytes)
                .map(KuduLambdaHandler::toResult);
    }

    private static final int PARTIAL_RESULT = 206;
    private static final long DEFAULT_START_RANGE = 1_024L;

    private static Optional<TrackRange> trackRange(LambdaPayload payload, Hash<K128> token) {
        return Track.parse(payload.path("/audio/")).map(track -> {
            var range =
                    payload.header("range").flatMap(Range::read).orElseGet(() -> new Range(0L, DEFAULT_START_RANGE));
            return new TrackRange(track, range, token);
        });
    }

    private static Hash<K128> token(LambdaPayload payload) {
        return HashIo.from(payload.queryParam("t"));
    }

    private static LambdaResult toResult(Kudu.AudioBytes audioBytes) {
        return LambdaResult.binary(
                PARTIAL_RESULT,
                audioBytes.bytes(),
                entry(
                        "content-type",
                        "audio/" + audioBytes.trackRange().track().format().suffix()),
                entry("accept-ranges", "bytes"),
                entry("content-range", audioBytes.chunk().rangeResponseHeader()),
                entry("content-length", String.valueOf(audioBytes.chunk().length())),
                entry("connection", "keep-alive"));
    }

    private static LambdaResult zippedJsonResult(byte[] bytes) {
        return LambdaResult.binary(
                OK,
                bytes,
                entry("content-type", "application/jsonlines"),
                entry("content-length", String.valueOf(bytes.length)),
                entry("content-encoding", "gzip"));
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + kudu + "]";
    }
}
