package io.github.pptobijas.torexitnodes.exitnode;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

@ConfigurationProperties("tor.exit-nodes")
record ExitNodeProperties(
        URI sourceUrl,
        Duration refreshInterval,
        Duration maxSnapshotAge,
        Duration connectTimeout,
        Duration readTimeout,
        DataSize maxResponseSize) {

    private static final Set<String> SUPPORTED_SCHEMES = Set.of("http", "https");
    private static final long MAX_BUFFERABLE_BYTES = Integer.MAX_VALUE;

    ExitNodeProperties {
        require(sourceUrl != null && isHttpUrl(sourceUrl), "source-url must be set to an absolute http or https URL");
        requirePositive(refreshInterval, "refresh-interval");
        requirePositive(maxSnapshotAge, "max-snapshot-age");
        requirePositive(connectTimeout, "connect-timeout");
        requirePositive(readTimeout, "read-timeout");
        require(maxResponseSize != null
                        && maxResponseSize.toBytes() > 0 && maxResponseSize.toBytes() <= MAX_BUFFERABLE_BYTES,
                "max-response-size must be set to a positive size smaller than 2GB");
        Duration maxRefreshGap = refreshInterval.plus(connectTimeout).plus(readTimeout);
        require(maxSnapshotAge.compareTo(maxRefreshGap) > 0,
                "max-snapshot-age (%s) must be longer than refresh-interval + connect-timeout + read-timeout (%s)"
                        .formatted(maxSnapshotAge, maxRefreshGap));
    }

    private static boolean isHttpUrl(URI url) {
        return url.isAbsolute() && url.getHost() != null
                && SUPPORTED_SCHEMES.contains(url.getScheme().toLowerCase(Locale.ROOT));
    }

    private static void requirePositive(Duration duration, String name) {
        require(duration != null && duration.isPositive(), name + " must be set to a positive duration");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
