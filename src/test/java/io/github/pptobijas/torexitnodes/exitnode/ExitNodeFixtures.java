package io.github.pptobijas.torexitnodes.exitnode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Inet4Address;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import org.springframework.util.unit.DataSize;

final class ExitNodeFixtures {

    static final URI SOURCE_URL = URI.create("https://check.torproject.org/exit-addresses");
    static final Duration REFRESH_INTERVAL = Duration.ofMinutes(15);
    static final Duration MAX_SNAPSHOT_AGE = Duration.ofHours(2);
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
    static final DataSize MAX_RESPONSE_SIZE = DataSize.ofMegabytes(5);

    static final Map<Inet4Address, Instant> EXIT_LIST_ADDRESSES = Map.of(
            Inet4Address.ofLiteral("192.0.2.10"), Instant.parse("2026-11-26T17:45:31Z"),
            Inet4Address.ofLiteral("198.51.100.20"), Instant.parse("2026-11-26T16:05:12Z"),
            Inet4Address.ofLiteral("198.51.100.21"), Instant.parse("2026-11-26T17:10:44Z"),
            Inet4Address.ofLiteral("203.0.113.30"), Instant.parse("2026-11-26T17:30:00Z"),
            Inet4Address.ofLiteral("192.0.2.40"), Instant.parse("2026-11-25T23:59:59Z"));

    private static final String EXIT_LIST_RESOURCE = "exit-addresses.txt";

    private ExitNodeFixtures() {
    }

    static String exitList() {
        try {
            return new ClassPathResource(EXIT_LIST_RESOURCE).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ExitNodeProperties properties(URI sourceUrl) {
        return new ExitNodeProperties(
                sourceUrl, REFRESH_INTERVAL, MAX_SNAPSHOT_AGE, CONNECT_TIMEOUT, READ_TIMEOUT, MAX_RESPONSE_SIZE);
    }
}
