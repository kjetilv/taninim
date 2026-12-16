package taninim.server;

import static com.github.kjetilv.uplift.util.MainSupport.PORTS_AVAILABLE;
import static com.github.kjetilv.uplift.util.MainSupport.boolArg;
import static com.github.kjetilv.uplift.util.MainSupport.intArg;
import static com.github.kjetilv.uplift.util.MainSupport.parameterMap;
import static com.github.kjetilv.uplift.util.MainSupport.possibleIntArg;

import module java.base;

public record Parameters(int port, int buffer) {
    public static Parameters parse(String[] args) {
        var map = parameterMap(args);
        var server = boolArg(map, "server") || possibleIntArg(map, "port").isPresent();
        return new Parameters(
                validatePort(intArg(map, "port", server ? PORT_80 : 0)),
                intArg(map, "buffer", DEFAULT_RESPONSE_LENGTH));
    }

    private static final int PORT_80 = 80;
    private static final int DEFAULT_RESPONSE_LENGTH = 64 * 1_024;

    private static int validatePort(int port) {
        if (port > PORTS_AVAILABLE) {
            throw new IllegalStateException("Invalid port: " + port);
        }
        return port > 0 ? port : PORT_80;
    }
}
