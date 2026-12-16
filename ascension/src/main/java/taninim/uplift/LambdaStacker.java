package taninim.uplift;

import static software.amazon.awscdk.services.lambda.Architecture.ARM_64;
import static software.amazon.awscdk.services.lambda.HttpMethod.DELETE;
import static software.amazon.awscdk.services.lambda.HttpMethod.GET;
import static software.amazon.awscdk.services.lambda.HttpMethod.POST;

import module java.base;

import software.amazon.awscdk.Duration;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.services.lambda.Code;
import software.amazon.awscdk.services.lambda.Function;
import software.amazon.awscdk.services.lambda.FunctionUrl;
import software.amazon.awscdk.services.lambda.FunctionUrlAuthType;
import software.amazon.awscdk.services.lambda.FunctionUrlCorsOptions;
import software.amazon.awscdk.services.lambda.HttpMethod;
import software.amazon.awscdk.services.lambda.IFunction;
import software.amazon.awscdk.services.lambda.Runtime;
import software.amazon.awscdk.services.s3.Bucket;
import software.amazon.awscdk.services.s3.IBucket;

@SuppressWarnings({"unused", "MagicNumber"})
public class LambdaStacker implements Consumer<Stack> {
    public static final String BUCKET_PROPERTY = "taninimBucket";

    @Override
    public void accept(Stack stack) {
        var taninimBucket = bucket(stack);
        stackYellin(stack, taninimBucket);
        stackKudu(stack, taninimBucket);
    }

    private static final String FB_SEC = "fbSec";
    private static final String BUCKET_ENV_VAR = "TANINIM_BUCKET";

    private static void stackYellin(Stack stack, IBucket taninimBucket) {
        var yellin = complete(functionBuilder(stack, "yellin-taninim")
                .description("Authorization and access control")
                .functionName("yellin-taninim")
                .code(Code.fromAsset("/lambdas/yellin.zip"))
                .environment(Map.of(
                        FB_SEC, get(FB_SEC),
                        BUCKET_ENV_VAR, get(BUCKET_PROPERTY))));
        taninimBucket.grantReadWrite(Objects.requireNonNull(yellin.getRole()));
        functionUrl(stack, "yellin-taninim-fu", yellin)
                .cors(corsOptions(List.of(POST, DELETE), List.of("Content-Type")))
                .build();
    }

    private static void stackKudu(Stack stack, IBucket taninimBucket) {
        var kudu = complete(functionBuilder(stack, "kudu-taninim")
                .description("Serves authorized audio streams")
                .functionName("kudu-taninim")
                .code(Code.fromAsset("/lambdas/kudu.zip"))
                .environment(Map.of(BUCKET_ENV_VAR, get(BUCKET_PROPERTY))));
        taninimBucket.grantRead(Objects.requireNonNull(kudu.getRole()));
        functionUrl(stack, "kudu-taninim-fu", kudu)
                .authType(FunctionUrlAuthType.NONE)
                .cors(corsOptions(List.of(GET), List.of("Content-Type", "Range")))
                .build();
    }

    private static Function.Builder functionBuilder(Stack stack, String id) {
        return Function.Builder.create(stack, id);
    }

    private static IFunction complete(Function.Builder builder) {
        IFunction yellinFunction = builder.handler("bootstrap")
                .architecture(ARM_64)
                .memorySize(128)
                .runtime(Runtime.PROVIDED_AL2023)
                .timeout(Duration.seconds(20))
                .build();
        return yellinFunction;
    }

    private static FunctionUrl.Builder functionUrl(Stack stack, String id, IFunction kuduFunction) {
        return FunctionUrl.Builder.create(stack, id).function(kuduFunction).authType(FunctionUrlAuthType.NONE);
    }

    private static FunctionUrlCorsOptions corsOptions(List<HttpMethod> methods, List<String> headers) {
        var builder = FunctionUrlCorsOptions.builder()
                .allowedMethods(methods)
                .allowedOrigins(List.of("https://kjetilv.github.io", "https://localhost:8443"))
                .maxAge(Duration.days(1))
                .allowCredentials(false);
        if (headers != null && !headers.isEmpty()) {
            builder.allowedHeaders(headers);
        }
        return builder.build();
    }

    private static String get(String property) {
        return Optional.ofNullable(System.getenv(property))
                .filter(value -> !value.isBlank() && !value.equals("null"))
                .orElseThrow(() -> new IllegalStateException(
                        property + " must be set in environment: `" + System.getenv(property) + "`"));
    }

    private static IBucket bucket(Stack stack) {
        return Bucket.fromBucketName(stack, "taninim-water-bucket", get(BUCKET_PROPERTY));
    }
}
