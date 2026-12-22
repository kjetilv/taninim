package taninim.yellin;

import static java.util.Objects.requireNonNull;

import module java.base;

import com.github.kjetilv.uplift.json.records.RecordReader;
import com.github.kjetilv.uplift.json.records.RecordWriter;
import com.github.kjetilv.uplift.lambda.LambdaHandlerSupport;
import com.github.kjetilv.uplift.lambda.LambdaPayload;
import com.github.kjetilv.uplift.lambda.LambdaResult;
import taninim.fb.ExtAuthResponse;
import taninim.fb.ExtAuthResponseRW;

public final class YellinLambdaHandler extends LambdaHandlerSupport {
    private final Yellin yellin;

    public YellinLambdaHandler(Yellin yellin) {
        this.yellin = requireNonNull(yellin, "ticketDispatcher");
    }

    @Override
    protected Optional<LambdaResult> lambdaResult(LambdaPayload payload) {
        if (payload.isPost()) {
            if (payload.isExactly("/auth")) {
                return handle(payload.body(), this::authenticate);
            } else if (payload.isExactly("/lease")) {
                return handle(payload.body(), this::addLease);
            }
        }
        if (payload.isExactly("DELETE", "/lease")) {
            return handle(payload.body(), this::removeLease);
        }
        return Optional.empty();
    }

    private LambdaResult authenticate(String body) {
        var extAuthResponse = RESPONSE_JSON_READER.read(body);
        return yellin.createLease(extAuthResponse)
                .map(result -> lambdaResult(LEASES_WRITER.write(result).toByteArray()))
                .orElseGet(errorSupplier(UNAUTHORIZED, "Failed to authenticate: {}", this));
    }

    private LambdaResult addLease(String body) {
        var acquire = LeasesRequest.acquire(body);
        var resultAuthed = yellin.requestLease(acquire)
                .map(LEASES_WRITER::write)
                .map(ByteArrayOutputStream::toByteArray)
                .map(LambdaHandlerSupport::lambdaResult);
        return resultAuthed.orElseGet(errorSupplier(BAD_REQUEST, "Failed to add lease: {}", this));
    }

    private LambdaResult removeLease(String body) {
        var release = LeasesRequest.release(body);
        return yellin.dismissLease(release)
                .map(result -> lambdaResult(LEASES_WRITER.write(result).toByteArray()))
                .orElseGet(errorSupplier(BAD_REQUEST, "Failed to remove lease: {}", this));
    }

    private static final RecordWriter<byte[], LeasesActivation, ByteArrayOutputStream> LEASES_WRITER =
            LeasesActivationRW.INSTANCE.jsonBytesWriter();
    private static final RecordReader<String, ExtAuthResponse> RESPONSE_JSON_READER =
            ExtAuthResponseRW.INSTANCE.jsonStringReader();

    private static Optional<LambdaResult> handle(String body, Function<String, LambdaResult> bodyHandler) {
        return Optional.ofNullable(body).map(bodyHandler);
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + yellin + "]";
    }
}
