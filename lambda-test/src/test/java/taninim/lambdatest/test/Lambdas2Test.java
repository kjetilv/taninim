package taninim.lambdatest.test;

import static org.assertj.core.api.Assertions.assertThat;

import module java.base;

import com.github.kjetilv.uplift.flambda.EmptyEnv;
import com.github.kjetilv.uplift.flambda.LambdaHarness;
import com.github.kjetilv.uplift.flambda.Reqs;
import com.github.kjetilv.uplift.flogs.BriefLogEntryFormatter;
import com.github.kjetilv.uplift.flogs.Flogs;
import com.github.kjetilv.uplift.flogs.LogLevel;
import com.github.kjetilv.uplift.hash.Hash;
import com.github.kjetilv.uplift.hash.HashIo;
import com.github.kjetilv.uplift.hash.HashKind;
import com.github.kjetilv.uplift.hash.HashKind.K128;
import com.github.kjetilv.uplift.json.rw.RecordWriter;
import com.github.kjetilv.uplift.kernel.io.BinaryWritable;
import com.github.kjetilv.uplift.lambda.LambdaClientSettings;
import com.github.kjetilv.uplift.lambda.LambdaHandler;
import com.github.kjetilv.uplift.s3.S3Accessor;
import com.github.kjetilv.uplift.synchttp.CorsSettings;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import taninim.TaninimSettings;
import taninim.fb.Authenticator;
import taninim.fb.ExtAuthResponse;
import taninim.fb.ExtAuthResponseRW;
import taninim.fb.ExtUser;
import taninim.kudu.Kudu;
import taninim.kudu.KuduLambdaHandler;
import taninim.music.medias.AlbumTrackIds;
import taninim.music.medias.MediaIds;
import taninim.yellin.DefaultYellin;
import taninim.yellin.LeasesActivation;
import taninim.yellin.LeasesActivationRW;
import taninim.yellin.LeasesData;
import taninim.yellin.LeasesDataRW;
import taninim.yellin.YellinLambdaHandler;

@SuppressWarnings({"MagicNumber", "SameParameterValue", "FieldCanBeLocal", "WeakerAccess", "unused"})
// @Timeout(3)
class Lambdas2Test {
    private Map<String, S3Data> s3 = new ConcurrentHashMap<>();
    private AtomicReference<Instant> time = new AtomicReference<>();
    private S3Accessor s3Accessor;
    private LambdaHandler kuduHandler;
    private LambdaHandler yellinHandler;
    private LambdaHarness yellinHarness;
    private LambdaHarness kuduHarness;
    private Reqs yellinReqs;
    private Reqs kuduReqs;

    @BeforeEach
    void setupAll() {
        setTime(Instant.EPOCH);

        s3Accessor = new MemoryS3(s3, this::now);
        s3Accessor.put("ids.json", idsJson);
        s3Accessor.put("media.jsonl.gz", zippedLibrary());

        var mediaIds = mediaIds(album(album1, track1a, track1b), album(album2, track2a, track2b, track2c));

        put("media-digest.bin", mediaIds);
        List.of(track1a, track1b, track2a, track2b, track2c).forEach(track -> putRandomBytes(track.asUuid() + ".m4a"));

        var timeRetriever = timeRetriever();

        var taninimSettings = new TaninimSettings(Duration.ofDays(1), Duration.ofHours(4), TRANSFER_SIZE);

        var kuduCors = new CorsSettings(List.of("*"), List.of("POST", "DELETE"), List.of("content-type"));

        var yellinCors = new CorsSettings(List.of("*"), List.of("GET"), List.of("content-type", "range"));

        var yellinClientSettings = new LambdaClientSettings(new EmptyEnv(), timeRetriever);

        var kuduClientSettings = new LambdaClientSettings(new EmptyEnv(), timeRetriever);

        yellinHandler = new YellinLambdaHandler(DefaultYellin.create(
                s3Accessor,
                yellinClientSettings.time(),
                taninimSettings.sessionDuration(),
                taninimSettings.leaseDuration(),
                FB_AUTHENTICATOR));

        kuduHandler = new KuduLambdaHandler(Kudu.create(kuduClientSettings, taninimSettings, () -> s3Accessor));

        yellinHarness = new LambdaHarness("yellin", yellinHandler, yellinCors, timeRetriever);
        kuduHarness = new LambdaHarness("kudu", kuduHandler, kuduCors, timeRetriever);

        logger().info("Kudu   : {}", kuduHarness);
        logger().info("Yellin : {}", yellinHarness);

        yellinReqs = yellinHarness.reqs();
        kuduReqs = kuduHarness.reqs();
    }

    @AfterEach
    void teardownAll() {
        s3.clear();
        s3 = null;
        s3Accessor = null;
        yellinHarness.close();
        kuduHarness.close();

        yellinHarness = null;
        kuduHarness = null;

        time = null;
        kuduHandler = null;
        yellinHandler = null;
    }

    @Test
    void shouldRejectStrangers() {
        var response = authAs(HashKind.K128.random().digest()).join();
        assertThat(response.statusCode()).isBetween(400, 500);
    }

    @Test
    void shouldAcceptKnownUser() {
        var response = ok(authAs(userId).join());
        var authResponse = leasesActivation(response.body());
        assertThat(authResponse.trackUUIDs()).isNullOrEmpty();
        assertThat(authResponse.token()).isNotBlank();
    }

    @Test
    void shouldBeAbleToRequestLease() {
        var authResponse = authAs(userId).join();
        var auth1 = leasesActivation(authResponse.body());
        assertThat(auth1.trackUUIDs()).isNullOrEmpty();

        var response = ok(lease(HashIo.from(auth1.token()), album2).join());
        var leasesActivation = LeasesActivationRW.INSTANCE.jsonStringReader().read(response.body());
        assertThat(leasesActivation.trackUUIDs()).containsExactly(track2a.digest(), track2b.digest(), track2c.digest());
    }

    @Test
    void shouldBeAbleToRequestLeaseAgain() {
        var authResponse = authAs(userId).join();
        var auth1 = leasesActivation(authResponse.body());
        assertThat(auth1.trackUUIDs()).isNullOrEmpty();

        var token = HashIo.<K128>from(auth1.token());
        var leaseResponse1 = ok(lease(token, album2).join());
        var leaseResponse2 = ok(lease(token, album1).join());

        var leasesActivation = LeasesActivationRW.INSTANCE.jsonStringReader().read(leaseResponse2.body());
        assertThat(leasesActivation.trackUUIDs())
                .containsExactlyInAnyOrder(
                        track1a.digest(), track1b.digest(), track2a.digest(), track2b.digest(), track2c.digest());
    }

    @Test
    void shouldBeAbleToDropLease() {
        var httpResponse = authAs(userId).join();
        var authResponse = leasesActivation(httpResponse.body());
        assertThat(authResponse.trackUUIDs()).isNullOrEmpty();

        var token = HashIo.<K128>from(authResponse.token());

        ok(lease(token, album2).join());
        ok(lease(token, album1).join());

        var dropResponse = ok(release(token, album2).join());
        var leasesDectivation = leasesActivation(dropResponse.body());

        assertThat(leasesDectivation.trackUUIDs()).containsExactlyInAnyOrder(track1a.digest(), track1b.digest());
    }

    @Test
    void shouldBeAbleToStreamAfterLease() {
        var authResponse = authAs(userId).join();
        var auth1 = leasesActivation(authResponse.body());
        assertThat(auth1.trackUUIDs()).isNullOrEmpty();

        var token = HashIo.<K128>from(auth1.token());
        ok(lease(token, album2).join());
        ok(lease(token, album1).join());

        var response = audioStream(token, track1a, "bytes=0-15").join();
        assertThat(response.statusCode()).isEqualTo(206);
    }

    @Test
    void shouldNotBeAbleToStreamAfterRelease() {
        var authResponse = authAs(userId).join();
        var auth1 = leasesActivation(authResponse.body());
        assertThat(auth1.trackUUIDs()).isNullOrEmpty();

        var token = HashIo.<K128>from(auth1.token());
        ok(lease(token, album2).join());
        ok(lease(token, album1).join());

        var response = audioStream(token, track1a, "bytes=0-15").join();
        assertThat(response.statusCode()).isEqualTo(206);

        ok(release(token, album2).join());

        assertThat(audioStream(token, track1a, "bytes=0-15").join().statusCode())
                .isEqualTo(206);
        assertThat(audioStream(token, track2a, "bytes=0-15").join().statusCode())
                .isEqualTo(401);

        ok(release(token, album1).join());

        assertThat(audioStream(token, track1a, "bytes=100-200").join().statusCode())
                .isEqualTo(401);
        assertThat(audioStream(token, track2a, "bytes=100-200").join().statusCode())
                .isEqualTo(401);
    }

    @Test
    void shouldBeAbleToStreamALotAfterLease() {
        var authResponse = authAs(userId).join();
        var auth1 = leasesActivation(authResponse.body());
        assertThat(auth1.trackUUIDs()).isNullOrEmpty();

        var token = HashIo.<K128>from(auth1.token());
        ok(lease(token, album2).join());
        ok(lease(token, album1).join());

        IntStream.range(0, 128)
                .mapToObj(i -> {
                    var start = i * 2;
                    var end = start + 1;
                    return audioStream(token, track1a, "bytes=" + start + "-" + end);
                })
                .forEach(action -> {
                    var response = action.join();
                    assertThat(response.statusCode()).isEqualTo(206);
                    assertThat(response.headers().firstValueAsLong("Content-Length"))
                            .hasValue(2L);
                });
    }

    @Test
    void shouldBeRestrictedToStreamingSize() {
        var authResponse = authAs(userId).join();
        var auth1 = leasesActivation(authResponse.body());
        assertThat(auth1.trackUUIDs()).isNullOrEmpty();

        var token = HashIo.<K128>from(auth1.token());
        ok(lease(token, album2).join());
        ok(lease(token, album1).join());

        var reqestedBytes = "bytes=0-%s".formatted(TRANSFER_SIZE - 1);
        var expectedContentRange = "bytes 0-%s/256".formatted(TRANSFER_SIZE - 1);

        assertThat(audioStream(token, track1a, "bytes=0-1024").join()).satisfies(response -> {
            assertThat(response.statusCode()).isEqualTo(206);
            assertThat(response.headers().allValues("content-range")).containsExactly(expectedContentRange);
        });
        assertThat(audioStream(token, track1a, reqestedBytes).join()).satisfies(response -> {
            assertThat(response.statusCode()).isEqualTo(206);
            assertThat(response.headers().allValues("content-range")).containsExactly(expectedContentRange);
            assertThat(response.headers().firstValueAsLong("content-length")).hasValue(8L);
        });
    }

    @Test
    void shouldBeAbleToDropLeaseAgain() {
        var authResponse = authAs(userId).join();
        var auth1 = leasesActivation(authResponse.body());
        var token = HashIo.<K128>from(auth1.token());

        var leaseResponse1 = ok(lease(token, album2).join());
        var leaseResponse2 = ok(lease(token, album1).join());
        var dropResponse1 = ok(release(token, album2).join());
        var dropResponse2 = ok(release(token, album1).join());

        var leasesDectivation = leasesActivation(dropResponse2.body());
        assertThat(leasesDectivation.trackUUIDs()).isNullOrEmpty();
    }

    @Test
    void shouldFindAlbumsAfterLease() {
        var authResponse = authAs(userId).join();
        var auth1 = leasesActivation(authResponse.body());
        assertThat(auth1.trackUUIDs()).isNullOrEmpty();

        var leaseResponse = ok(lease(HashIo.from(auth1.token()), album2).join());

        var authResponse2 = authAs(userId).join();
        var auth2 = leasesActivation(authResponse2.body());
        assertThat(auth2.token()).isEqualTo(auth1.token());
        assertThat(auth2.trackUUIDs()).containsExactly(track2a.digest(), track2b.digest(), track2c.digest());
    }

    @Test
    void leaseShouldTimeOut() {
        var authResponse = authAs(userId).join();
        var auth1 = leasesActivation(authResponse.body());

        var leaseResponse = ok(lease(HashIo.from(auth1.token()), album2).join());

        passTime(Duration.ofHours(6));

        var authResponse2 = authAs(userId).join();
        var auth2 = leasesActivation(authResponse2.body());
        assertThat(auth2.token()).isNotEqualTo(auth1.token());
        assertThat(auth2.trackUUIDs()).isNullOrEmpty();
    }

    @Test
    void shouldRenewLeaseAfterTimeout() {
        var authResponse1 = authAs(userId).join();
        var auth1 = leasesActivation(authResponse1.body());

        var leaseResponse = ok(lease(HashIo.from(auth1.token()), album2).join());

        passTime(Duration.ofDays(1));

        var tooLateLeaseResponse = lease(HashIo.from(auth1.token()), album2).join();
        assertThat(tooLateLeaseResponse.statusCode()).isEqualTo(400);

        var authResponse2 = authAs(userId).join();
        var auth2 = leasesActivation(authResponse2.body());
        assertThat(auth2.token()).isNotEqualTo(auth1.token());
        assertThat(auth2.trackUUIDs()).isNullOrEmpty();

        var renewedLeaseResponse = ok(lease(HashIo.from(auth2.token()), album1).join());

        var reauthResponse = leasesActivation(renewedLeaseResponse.body());
        assertThat(reauthResponse.trackUUIDs()).containsExactly(track1a.digest(), track1b.digest());
    }

    private CompletableFuture<HttpResponse<String>> release(Hash<K128> token, Hash<K128> album) {
        return lease("DELETE", token, album);
    }

    private CompletableFuture<HttpResponse<String>> lease(Hash<K128> token, Hash<K128> album) {
        return lease("POST", token, album);
    }

    private CompletableFuture<HttpResponse<String>> authAs(String id) {
        return yellinReqs.path("/auth").execute("POST", extAuthResponse(id));
    }

    private CompletableFuture<HttpResponse<String>> audioStream(Hash<K128> token, Hash<K128> track, String range) {
        var headers = Optional.ofNullable(range)
                .map(header -> Map.of("Range", header))
                .orElseGet(Collections::emptyMap);
        var formatted = "/audio/%1$s.m4a?t=%2$s".formatted(track.digest(), token.digest());
        return kuduReqs.path(formatted).get(headers);
    }

    private void putRandomBytes(String file) {
        var bytes = new byte[256];
        ThreadLocalRandom.current().nextBytes(bytes);
        s3Accessor.put(file, bytes);
    }

    private InstantSource timeRetriever() {
        return this.time::get;
    }

    private void put(String file, BinaryWritable id) {
        try (var boas = new ByteArrayOutputStream();
                var dos = new DataOutputStream(boas)) {
            id.writeTo(dos);
            dos.close();
            s3Accessor.put(file, boas.toByteArray());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private CompletableFuture<HttpResponse<String>> lease(String method, Hash<K128> token, Hash<K128> album) {
        return yellinReqs
                .path("/lease")
                .execute(
                        method,
                        LEASES_DATA_WRITER
                                .write(new LeasesData(userId, token.digest(), album.digest()))
                                .toString());
    }

    private void setTime(Instant time) {
        this.time.set(time);
    }

    private void passTime(TemporalAmount duration) {
        this.time.updateAndGet(time -> time.plus(duration));
    }

    private Instant now() {
        return time.get();
    }

    private static final Hash<K128> album1 = HashKind.K128.random();
    private static final Hash<K128> track1a = HashKind.K128.random();
    private static final Hash<K128> track1b = HashKind.K128.random();
    private static final Hash<K128> album2 = HashKind.K128.random();
    private static final Hash<K128> track2a = HashKind.K128.random();
    private static final Hash<K128> track2b = HashKind.K128.random();
    private static final Hash<K128> track2c = HashKind.K128.random();
    private static final String userId = HashKind.K128.random().digest();
    private static final Authenticator FB_AUTHENTICATOR =
            authResponse -> Optional.of(new ExtUser("dave", authResponse.userID()));
    private static final String idsJson =
            // language=json
            """
            {
              "acl": [
                {
                  "ser": "%s"
                }
              ]
            }
            """.formatted(userId);
    private static final String mediasJson =
            // language=json
            """
            [
              {
                "uuid": "%s",
                "name": "Buer: Book of Angels vol. 31",
                "artist": "Brian Marsella",
                "year": 2017,
                "artists": [
                  {
                    "uuid": "DZ8tx-pzPFa3UES6gswUYg",
                    "name": "Brian Marsella"
                  },
                  {
                    "uuid": "PYlV94yfO42XwBkNOQzLGQ",
                    "name": "Kenny Wollesen"
                  },
                  {
                    "uuid": "-QQNc2RfMaCH_VRyRsnVHw",
                    "name": "Trevor Dunn"
                  },
                  {
                    "uuid": "kpK9rVmrMO_opipEA3MhsA",
                    "name": "John Zorn"
                  },
                  {
                    "uuid": "ptJqfOSWN5a-Ky4VFSJSEQ",
                    "name": "Brian Marsella Trio"
                  }
                ],
                "credits": [
                  {
                    "artist": "Brian Marsella",
                    "credit": "Piano"
                  },
                  {
                    "artist": "Kenny Wollesen",
                    "credit": "Drums"
                  },
                  {
                    "artist": "Trevor Dunn",
                    "credit": "Bass"
                  },
                  {
                    "artist": "John Zorn",
                    "credit": "Arranged By"
                  },
                  {
                    "artist": "Brian Marsella",
                    "credit": "Arranged By"
                  },
                  {
                    "artist": "Brian Marsella Trio"
                  },
                  {
                    "artist": "John Zorn"
                  }
                ],
                "prodCredits": [
                  {
                    "name": "Aaron Nevezie",
                    "credit": "Recorded By, Mixed By"
                  },
                  {
                    "name": "John Zorn",
                    "credit": "Producer [Produced By]"
                  },
                  {
                    "name": "Scott Hull (2)",
                    "credit": "Mastered By"
                  },
                  {
                    "name": "M. Jarrault",
                    "credit": "Illustration"
                  },
                  {
                    "name": "Kazunori Sugiyama",
                    "credit": "Executive-Producer [Associate Producer]"
                  },
                  {
                    "name": "John Zorn",
                    "credit": "Executive-Producer"
                  },
                  {
                    "name": "Heung-Heung Chin",
                    "credit": "Design"
                  },
                  {
                    "name": "Chippy (3)",
                    "credit": "Design"
                  },
                  {
                    "name": "John Zorn",
                    "credit": "Composed By [All Music Composed By]"
                  }
                ],
                "sections": [
                  {
                    "name": "1",
                    "tracks": [
                      {
                        "uuid": "%s",
                        "no": "1",
                        "name": "Jekusiel",
                        "seconds": 308
                      },
                      {
                        "uuid": "%s",
                        "no": "2",
                        "name": "Diniel",
                        "seconds": 259
                      }
                    ]
                  }
                ],
                "obi": "obi-1",
                "discog": "https://www.discogs.com/release/10215523-John-Zorn-Brian-Marsella-Trio-Buer-Book-Of-Angels-Volume-31",
                "discogImage": "https://i.discogs.com/SKSiB7vvKEWDEJL_s7EkpPw3Q127i-ixoDhX1b8JmLw/rs:fit/g:sm/q:40/h:150/w:150/czM6Ly9kaXNjb2dz/LWRhdGFiYXNlLWlt/YWdlcy9SLTEwMjE1/NTIzLTE0OTM1NDE5/ODUtMTU4OS5qcGVn.jpeg",
                "compilation": true,
                "series": [
                  {
                    "name": "Archival Series"
                  },
                  {
                    "name": "Book Of Angels"
                  }
                ]
              },
              {
                "uuid": "%s",
                "name": "Yankees",
                "artist": "Derek Bailey, George Lewis, John Zorn",
                "year": 1998,
                "artists": [
                  {
                    "uuid": "bfqedqONOwKiPnrTfBrXeQ",
                    "name": "Derek Bailey"
                  },
                  {
                    "uuid": "ALohcUuMMEOyHsW4vril7w",
                    "name": "George Lewis"
                  },
                  {
                    "uuid": "kpK9rVmrMO_opipEA3MhsA",
                    "name": "John Zorn"
                  }
                ],
                "credits": [
                  {
                    "artist": "George Lewis",
                    "credit": "Trombone"
                  },
                  {
                    "artist": "John Zorn",
                    "credit": "Alto Saxophone, Soprano Saxophone, Clarinet, Featuring [Game Calls]"
                  },
                  {
                    "artist": "Derek Bailey",
                    "credit": "Acoustic Guitar, Electric Guitar"
                  },
                  {
                    "artist": "John Zorn"
                  },
                  {
                    "artist": "George Lewis"
                  },
                  {
                    "artist": "Derek Bailey"
                  }
                ],
                "prodCredits": [
                  {
                    "name": "Martin Bisi",
                    "credit": "Recorded By"
                  },
                  {
                    "name": "Howie Weinberg",
                    "credit": "Mastered By"
                  }
                ],
                "sections": [
                  {
                    "name": "1",
                    "tracks": [
                      {
                        "uuid": "%s",
                        "no": "1",
                        "name": "City City City",
                        "seconds": 509
                      },
                      {
                        "uuid": "%s",
                        "no": "2",
                        "name": "The Legend Of Enos Slaughter",
                        "seconds": 566
                      },
                      {
                        "uuid": "%s",
                        "no": "3",
                        "name": "Who's On First",
                        "seconds": 195
                      }
                    ]
                  }
                ],
                "discog": "https://www.discogs.com/release/1147845-Derek-Bailey-George-Lewis-John-Zorn-Yankees",
                "discogImage": "https://i.discogs.com/ArKKqO8J7ftuYQpKA1XAoRhg3dY-U9iixERzF6hyCAM/rs:fit/g:sm/q:40/h:150/w:150/czM6Ly9kaXNjb2dz/LWRhdGFiYXNlLWlt/YWdlcy9SLTExNDc4/NDUtMTE5NTk3Mzk0/My5qcGVn.jpeg",
                "compilation": true
              }
            ]
            """.formatted(
                            album1.digest(),
                            track1a.digest(),
                            track2a.digest(),
                            album2.digest(),
                            track2a.digest(),
                            track2b.digest(),
                            track2c.digest());
    private static final RecordWriter<String, LeasesData, StringBuilder> LEASES_DATA_WRITER =
            LeasesDataRW.INSTANCE.jsonStringWriter();
    private static final int TRANSFER_SIZE = 8;

    static {
        Flogs.initialize(LogLevel.INFO, new BriefLogEntryFormatter());
    }

    private static LeasesActivation leasesActivation(String body) {
        return LeasesActivationRW.INSTANCE.jsonStringReader().read(body);
    }

    private static HttpResponse<String> ok(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        return response;
    }

    private static byte[] zippedLibrary() {
        var gz = new ByteArrayOutputStream();
        try (var printWriter = new PrintWriter(new OutputStreamWriter(gz, StandardCharsets.UTF_8))) {
            printWriter.println(mediasJson);
        }
        return gz.toByteArray();
    }

    private static String extAuthResponse(String userId) {
        var expirationTime = BigInteger.valueOf(Instant.now().getEpochSecond())
                .add(BigInteger.valueOf(Duration.ofHours(1).getSeconds()));
        return ExtAuthResponseRW.INSTANCE
                .jsonStringWriter()
                .write(new ExtAuthResponse(
                        userId,
                        HashKind.K128.random().digest(),
                        HashKind.K128.random().digest(),
                        Duration.ofHours(1),
                        expirationTime))
                .toString();
    }

    private static void close(Closeable lambda) {
        if (lambda != null) {
            try {
                lambda.close();
            } catch (Exception e) {
                logger().warn("Failed to close {}", lambda, e);
            }
        }
    }

    private static Logger logger() {
        return LoggerFactory.getLogger(Lambdas2Test.class);
    }

    private static MediaIds mediaIds(AlbumTrackIds... albumTrackIds) {
        return new MediaIds(Arrays.asList(albumTrackIds));
    }

    @SafeVarargs
    private static AlbumTrackIds album(Hash<K128> albumId, Hash<K128>... tracks) {
        return new AlbumTrackIds(albumId, Arrays.asList(tracks));
    }
}
