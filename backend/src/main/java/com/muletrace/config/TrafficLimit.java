package com.muletrace.config;

import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;

/**
 * Hosting is paid by use, so one address may only use so much of it: requests in a minute, and
 * bytes sent to it in an hour. An open dashboard makes about 210 requests a minute. It sits in
 * Tomcat, in front of everything else, because only Tomcat knows the size after compression.
 */
class TrafficLimit extends ValveBase {

    static final long REQUESTS_A_MINUTE = 1200;
    static final long BYTES_AN_HOUR = 300_000_000;

    /** Counts for the current minute or hour, and starts again from zero in the next one. */
    static class Window {

        private final long millis;
        private final LongSupplier clock;
        private Map<String, Long> used = new ConcurrentHashMap<>();
        private long current;

        Window(long millis, LongSupplier clock) {
            this.millis = millis;
            this.clock = clock;
        }

        synchronized long add(String address, long amount) {
            long now = clock.getAsLong() / millis;
            if (now != current) {
                current = now;
                used = new ConcurrentHashMap<>();
            }
            return used.merge(address, amount, Long::sum);
        }
    }

    private final Window requests;
    private final Window bytes;

    TrafficLimit() {
        this(System::currentTimeMillis);
    }

    TrafficLimit(LongSupplier clock) {
        super(true);
        requests = new Window(60_000, clock);
        bytes = new Window(3_600_000, clock);
    }

    boolean allows(String address) {
        return requests.add(address, 1) <= REQUESTS_A_MINUTE && bytes.add(address, 0) < BYTES_AN_HOUR;
    }

    void sent(String address, long size) {
        bytes.add(address, size);
    }

    /** One home or phone has a whole block of IPv6 addresses, so the first half of it counts. */
    static String key(String address) {
        if (address == null || !address.contains(":")) {
            return String.valueOf(address);
        }
        String[] parts = address.split(":", -1);
        return String.join(":", java.util.Arrays.copyOf(parts, Math.min(4, parts.length)));
    }

    @Override
    public void invoke(Request request, Response response) throws IOException, ServletException {
        String address = key(request.getRemoteAddr());
        if (!allows(address)) {
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Too much traffic from your address. Try again later\"}");
            return;
        }
        try {
            getNext().invoke(request, response);
        } finally {
            response.finishResponse();
            sent(address, response.getBytesWritten(true));
        }
    }
}
