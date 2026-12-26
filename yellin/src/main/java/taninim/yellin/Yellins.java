package taninim.yellin;

import module java.base;

import com.github.kjetilv.uplift.json.Json;
import com.github.kjetilv.uplift.s3.S3Accessor;
import com.github.kjetilv.uplift.util.OnDemand;
import taninim.fb.Authenticator;
import taninim.music.legal.ArchivedLeasesRegistry;
import taninim.music.legal.CloudMediaLibrary;
import taninim.music.legal.S3Archives;
import taninim.music.medias.MediaIds;
import taninim.music.medias.MediaLibrary;
import taninim.music.medias.UserAuths;

public final class Yellins {
    public static Yellin create(
            S3Accessor s3Accessor,
            InstantSource time,
            Duration sessionDuration,
            Duration ticketDuration,
            taninim.fb.Authenticator authenticator) {
        var s3Archives = S3Archives.create(s3Accessor);
        var mediaLibrary = CloudMediaLibrary.create(s3Accessor, time);
        var leasesRegistry = ArchivedLeasesRegistry.create(s3Archives, ticketDuration, time);

        var onDemand = new OnDemand(time);

        var users = onDemand.<List<String>>after(REFRESH_INTERVAL).get(() -> ids(mediaLibrary));

        var mediaIds = onDemand.<MediaIds>after(REFRESH_INTERVAL).get(() -> mediaIds(mediaLibrary));

        var retrieveAuthIds = onDemand.<UserAuths>after(REFRESH_INTERVAL).get(() -> retriveAuthIds(mediaLibrary));

        Consumer<UserAuths> updateAuthIds = userAuths -> updateAuthIds(mediaLibrary, userAuths);

        Consumer<UserAuths> forceUpdate = userAuths -> onDemand.force(retrieveAuthIds, userAuths);

        var authorizer = DefaultAuthorizer.create(
                retrieveAuthIds, updateAuthIds.andThen(forceUpdate), sessionDuration, ticketDuration, time);

        Authenticator userAuthenticator = authResponse -> authenticator
                .authenticate(authResponse)
                .filter(extUser -> users.get().contains(extUser.id()));

        return new DefaultYellin(userAuthenticator, authorizer, leasesRegistry, mediaIds, ticketDuration, time);
    }

    private Yellins() {}

    private static final TemporalAmount REFRESH_INTERVAL = Duration.ofHours(1);

    private static MediaIds mediaIds(MediaLibrary mediaLibrary) {
        return mediaLibrary.stream("media-digest.bin")
                .map(inputStream -> MediaIds.from(new DataInputStream(inputStream)))
                .orElseGet(MediaIds::new);
    }

    @SuppressWarnings("unchecked")
    private static List<String> ids(MediaLibrary mediaLibrary) {
        return mediaLibrary.stream("ids.json")
                .map(inputStream -> {
                    var acls = (Map<?, ?>) Json.Io.streams().read(inputStream);
                    var acl = (List<Map<String, Object>>) acls.get("acl");
                    return acl.stream()
                            .map(map -> map.get("ser"))
                            .map(String::valueOf)
                            .toList();
                })
                .orElseGet(Collections::emptyList);
    }

    private static UserAuths retriveAuthIds(MediaLibrary mediaLibrary) {
        return mediaLibrary.stream("auth-digest.bin")
                .map(inputStream -> UserAuths.from(new DataInputStream(inputStream)))
                .orElseGet(UserAuths::new);
    }

    private static void updateAuthIds(MediaLibrary mediaLibrary, UserAuths userAuths) {
        mediaLibrary.write("auth-digest.bin", outputStream -> {
            try (var dos = new DataOutputStream(outputStream)) {
                userAuths.writeTo(dos);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to write " + userAuths, e);
            }
        });
    }
}
