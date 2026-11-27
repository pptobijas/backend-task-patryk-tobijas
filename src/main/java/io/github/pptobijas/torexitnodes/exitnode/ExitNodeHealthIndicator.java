package io.github.pptobijas.torexitnodes.exitnode;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

@Component
class ExitNodeHealthIndicator implements HealthIndicator {

    private static final String REASON = "reason";
    private static final String FETCHED_AT = "fetchedAt";
    private static final String ADDRESSES = "addresses";

    private final ExitNodeCache cache;

    ExitNodeHealthIndicator(ExitNodeCache cache) {
        this.cache = cache;
    }

    @Override
    public Health health() {
        return cache.status()
                .map(ExitNodeHealthIndicator::toHealth)
                .orElseGet(() -> Health.down().withDetail(REASON, "Tor exit list not loaded yet").build());
    }

    private static Health toHealth(ExitNodeCache.Status status) {
        if (!status.usable()) {
            return Health.down()
                    .withDetail(REASON, "Tor exit list is older than max-snapshot-age")
                    .withDetail(FETCHED_AT, status.fetchedAt())
                    .build();
        }
        return Health.up()
                .withDetail(FETCHED_AT, status.fetchedAt())
                .withDetail(ADDRESSES, status.addresses())
                .build();
    }
}
