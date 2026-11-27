package io.github.pptobijas.torexitnodes.exitnode;

import java.net.Inet4Address;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ExitNodeCache {

    private static final Logger log = LoggerFactory.getLogger(ExitNodeCache.class);

    private static final String NEVER_REFRESHED = "never";

    private final ExitListClient client;
    private final URI sourceUrl;
    private final Duration maxSnapshotAge;
    private final InstantSource instantSource;

    private volatile Snapshot snapshot;
    private boolean lastRefreshFailed;

    ExitNodeCache(ExitListClient client, ExitNodeProperties properties, InstantSource instantSource) {
        this.client = client;
        this.sourceUrl = properties.sourceUrl();
        this.maxSnapshotAge = properties.maxSnapshotAge();
        this.instantSource = instantSource;
    }

    @Scheduled(fixedDelayString = "${tor.exit-nodes.refresh-interval}")
    void refresh() {
        Snapshot previous = snapshot;
        try {
            Map<Inet4Address, Instant> lastSeenByAddress = client.fetchExitNodes();
            snapshot = new Snapshot(lastSeenByAddress, instantSource.instant());
            if (lastRefreshFailed) {
                log.info("Tor exit list refresh recovered, loaded {} addresses", lastSeenByAddress.size());
            } else if (previous == null) {
                log.info("Loaded {} Tor exit addresses", lastSeenByAddress.size());
            } else {
                log.debug("Refreshed {} Tor exit addresses", lastSeenByAddress.size());
            }
            lastRefreshFailed = false;
        } catch (RuntimeException e) {
            Object lastSuccess = previous == null ? NEVER_REFRESHED : previous.fetchedAt();
            if (lastRefreshFailed) {
                log.warn("Tor exit list refresh from {} failed again (last successful refresh: {}): {}",
                        sourceUrl, lastSuccess, NestedExceptionUtils.getMostSpecificCause(e).toString());
            } else {
                log.warn("Tor exit list refresh from {} failed (last successful refresh: {})",
                        sourceUrl, lastSuccess, e);
            }
            lastRefreshFailed = true;
        }
    }

    ExitNodeLookup lookup(Inet4Address address) {
        if (isNonPublic(address)) {
            return new ExitNodeLookup.NotFound();
        }
        Snapshot current = snapshot;
        if (current == null || !isUsable(current)) {
            return new ExitNodeLookup.Unavailable();
        }
        Instant lastSeenAt = current.lastSeenByAddress().get(address);
        return lastSeenAt == null ? new ExitNodeLookup.NotFound() : new ExitNodeLookup.Found(lastSeenAt);
    }

    Optional<Status> status() {
        return Optional.ofNullable(snapshot)
                .map(current -> new Status(current.fetchedAt(), current.lastSeenByAddress().size(), isUsable(current)));
    }

    private boolean isUsable(Snapshot current) {
        return !instantSource.instant().isAfter(current.fetchedAt().plus(maxSnapshotAge));
    }

    private static boolean isNonPublic(Inet4Address address) {
        return address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress();
    }

    record Status(Instant fetchedAt, int addresses, boolean usable) {
    }

    private record Snapshot(Map<Inet4Address, Instant> lastSeenByAddress, Instant fetchedAt) {

        Snapshot {
            lastSeenByAddress = Map.copyOf(lastSeenByAddress);
        }
    }
}
