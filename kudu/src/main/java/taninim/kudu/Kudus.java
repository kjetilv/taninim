package taninim.kudu;

import module java.base;

import com.github.kjetilv.uplift.lambda.LambdaClientSettings;
import com.github.kjetilv.uplift.s3.S3AccessorFactory;
import taninim.TaninimSettings;
import taninim.music.LeasesRegistry;
import taninim.music.legal.ArchivedLeasesRegistry;
import taninim.music.legal.CloudMediaLibrary;
import taninim.music.legal.S3Archives;
import taninim.music.medias.MediaLibrary;

public final class Kudus {
    public static Kudu create(
            LambdaClientSettings clientSettings, TaninimSettings taninimSettings, S3AccessorFactory s3AccessorFactory) {
        var s3Accessor = s3AccessorFactory.create();
        var time = clientSettings.time();
        return create(
                ArchivedLeasesRegistry.create(S3Archives.create(s3Accessor), taninimSettings.leaseDuration(), time),
                CloudMediaLibrary.create(s3Accessor, time),
                taninimSettings.transferSize(),
                time);
    }

    public static Kudu create(
            LeasesRegistry leasesRegistry, MediaLibrary mediaLibrary, int transferSize, InstantSource time) {
        return new DefaultKudu(leasesRegistry, mediaLibrary, transferSize, time);
    }

    private Kudus() {}
}
