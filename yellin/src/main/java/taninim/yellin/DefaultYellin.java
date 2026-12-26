package taninim.yellin;

import static com.github.kjetilv.uplift.hash.HashKind.K128;
import static java.util.Objects.requireNonNull;

import module java.base;
import module taninim.taninim;

import com.github.kjetilv.uplift.hash.Hash;
import com.github.kjetilv.uplift.hash.HashIo;
import taninim.fb.Authenticator;
import taninim.fb.ExtAuthResponse;
import taninim.fb.ExtUser;

final class DefaultYellin implements Yellin {
    private final Authenticator authenticator;
    private final Authorizer authorizer;
    private final LeasesRegistry leasesRegistry;
    private final Supplier<MediaIds> mediaIds;
    private final Duration leaseTime;
    private final InstantSource time;

    DefaultYellin(
            Authenticator authenticator,
            Authorizer authorizer,
            LeasesRegistry leasesRegistry,
            Supplier<MediaIds> mediaIds,
            Duration leaseTime,
            InstantSource time) {
        this.authenticator = requireNonNull(authenticator, "authenticator");
        this.authorizer = requireNonNull(authorizer, "authorizer");
        this.leasesRegistry = requireNonNull(leasesRegistry, "ticketOffice");
        this.mediaIds = requireNonNull(mediaIds, "mediaIds");
        this.leaseTime = requireNonNull(leaseTime, "ticketDuration");
        this.time = requireNonNull(time, "time");
    }

    @Override
    public Authed<LeasesActivation> currentLease(ExtAuthResponse extAuthResponse) {
        return currentOrRefreshed(extAuthResponse, false);
    }

    @Override
    public Authed<LeasesActivation> createLease(ExtAuthResponse extAuthResponse) {
        return currentOrRefreshed(extAuthResponse, true);
    }

    @Override
    public Authed<LeasesActivation> requestLease(LeasesRequest leasesRequest) {
        var time = this.time.instant();
        var userId = leasesRequest.leasesData().userId();
        return authorizer
                .login(userId, false)
                .filterOr(
                        userAuth -> userAuth.validAt(time),
                        () -> Authed.unauthorized("User " + userId + "not logged in @ " + time))
                .flatMap(_ -> {
                    var userRequest = userRequest(leasesRequest);
                    return authorizer
                            .authorize(userRequest)
                            .map(authorized -> requestedActivation(authorized, leasesRequest, time))
                            .map(this::storeActivated);
                });
    }

    @Override
    public Authed<LeasesActivation> dismissLease(LeasesRequest leasesRequest) {
        return authorizer
                .deauthorize(userRequest(leasesRequest))
                .map(this::requestedDismissal)
                .map(this::storeDeactivated);
    }

    private Authed<LeasesActivation> currentOrRefreshed(ExtAuthResponse extAuthResponse, boolean refresh) {
        var time = this.time.instant();
        return Authed.require(authenticator.authenticate(extAuthResponse))
                .flatMap(auth -> authorizer
                        .login(auth.id(), refresh)
                        .filter(userAuth -> userAuth.validAt(time))
                        .map(userAuth -> initialActivation(auth, userAuth, time))
                        .map(this::storeActivated));
    }

    private LeasesActivation initialActivation(ExtUser fbUser, UserAuth userAuth, Instant time) {
        return new LeasesActivation(
                fbUser.name(),
                fbUser.id(),
                userAuth.token().digest(),
                tracks(userAuth, time).stream().map(Hash::digest).toList(),
                userAuth.expiry());
    }

    private LeasesActivation requestedActivation(UserAuth userAuth, LeasesRequest leasesRequest, Instant time) {
        return new LeasesActivation(
                null,
                leasesRequest.leasesData().userId(),
                leasesRequest.leasesData().token(),
                tracks(userAuth, time).stream().map(Hash::digest).toList(),
                userAuth.expiry());
    }

    private LeasesActivation requestedDismissal(UserAuth deauthorized) {
        var tracks =
                tracks(deauthorized, time.instant()).stream().map(Hash::digest).toList();
        return new LeasesActivation(
                null, deauthorized.userId(), deauthorized.token().digest(), tracks, deauthorized.expiry());
    }

    private LeasesActivation storeActivated(LeasesActivation activation) {
        return store(activation, false);
    }

    private LeasesActivation storeDeactivated(LeasesActivation activation) {
        return store(activation, true);
    }

    private LeasesActivation store(LeasesActivation activation, boolean replace) {
        var leasePeriod = new LeasePeriod(time.instant(), leaseTime);
        var leasesPath = leasesPath(activation, leasePeriod);
        var trackUuids = trackUuids(activation);
        var lapse = leasePeriod.getLapse();
        var activePath =
                replace ? leasesPath.replaceTracks(trackUuids, lapse) : leasesPath.addTracks(trackUuids, lapse);
        leasesRegistry.activate(activePath.leases(), leasePeriod);
        return activation;
    }

    private LeasesPath leasesPath(LeasesActivation activation, LeasePeriod leasePeriod) {
        return leasesRegistry
                .active(HashIo.from(activation.token()))
                .orElseGet(() -> leasesRegistry.activate(new Leases(HashIo.from(activation.token())), leasePeriod));
    }

    private List<Hash<K128>> tracks(UserAuth userAuth, Instant time) {
        return userAuth.albumLeases().stream()
                .filter(auth -> auth.validAt(time))
                .flatMap(this::trackUuids)
                .toList();
    }

    private Stream<Hash<K128>> trackUuids(UserAuth.AlbumLease auth) {
        if (auth == null) {
            throw new IllegalArgumentException("Null auth");
        }
        var albumTracks = mediaIds.get().albumTracks();
        var value = albumTracks.get(auth.albumId());
        return value == null ? Stream.empty() : value.stream();
    }

    private static List<Hash<K128>> trackUuids(LeasesActivation activation) {
        return activation.trackUUIDs().stream().<Hash<K128>>map(HashIo::from).toList();
    }

    private static UserRequest userRequest(LeasesRequest leasesRequest) {
        var data = leasesRequest.leasesData();
        return new UserRequest(data.userId(), HashIo.from(data.token()), HashIo.from(data.album()));
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + leasesRegistry + "]";
    }
}
