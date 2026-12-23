/// @jenesis.plugin uplift.json.gen
/// @jenesis.main taninim.yellin.Main
/// @jenesis.bom openjavaformat:tool/pin-format.properties
/// @jenesis.release 25
module taninim.yellin {
    requires java.compiler;
    requires taninim.fb;
    requires taninim.taninim;
    requires uplift.flogs;
    requires uplift.hash;
    requires uplift.json;
    requires uplift.json.anno;
    requires uplift.json.gen;
    requires uplift.json.mame;
    requires uplift.kernel;
    requires uplift.lambda;
    requires uplift.s3;
    requires uplift.util;

    exports taninim.yellin;

    //noinspection JavaModuleDefinition
    opens taninim.yellin to
            org.graalvm.nativeimage.guest.staging;
}
