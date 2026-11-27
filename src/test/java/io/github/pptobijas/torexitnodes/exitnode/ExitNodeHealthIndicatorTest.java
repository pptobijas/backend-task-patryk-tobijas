package io.github.pptobijas.torexitnodes.exitnode;

import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.MAX_SNAPSHOT_AGE;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.REFRESH_INTERVAL;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.SOURCE_URL;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.properties;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.BDDMockito.given;

import java.net.Inet4Address;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.web.client.ResourceAccessException;

@ExtendWith(MockitoExtension.class)
class ExitNodeHealthIndicatorTest {

    private static final ExitNodeProperties PROPERTIES = properties(SOURCE_URL);

    private static final Instant FETCHED_AT = Instant.parse("2026-11-26T18:00:00Z");
    private static final Map<Inet4Address, Instant> EXIT_LIST = Map.of(
            Inet4Address.ofLiteral("192.0.2.10"), Instant.parse("2026-11-26T17:45:31Z"),
            Inet4Address.ofLiteral("198.51.100.20"), Instant.parse("2026-11-26T16:05:12Z"));

    private final AtomicReference<Instant> now = new AtomicReference<>(FETCHED_AT);

    @Mock
    private ExitListClient client;

    private ExitNodeCache cache;
    private ExitNodeHealthIndicator healthIndicator;

    @BeforeEach
    void createHealthIndicator() {
        cache = new ExitNodeCache(client, PROPERTIES, now::get);
        healthIndicator = new ExitNodeHealthIndicator(cache);
    }

    @Test
    void reportsDownBeforeExitListIsLoaded() {
        // when
        Health health = healthIndicator.health();

        // then
        assertSoftly(softly -> {
            softly.assertThat(health.getStatus()).isEqualTo(Status.DOWN);
            softly.assertThat(health.getDetails()).containsOnly(entry("reason", "Tor exit list not loaded yet"));
        });
    }

    @Test
    void reportsUpWithFetchTimeAndAddressCountOnceExitListIsLoaded() {
        // given
        given(client.fetchExitNodes()).willReturn(EXIT_LIST);
        cache.refresh();

        // when
        Health health = healthIndicator.health();

        // then
        assertSoftly(softly -> {
            softly.assertThat(health.getStatus()).isEqualTo(Status.UP);
            softly.assertThat(health.getDetails())
                    .containsOnly(entry("fetchedAt", FETCHED_AT), entry("addresses", EXIT_LIST.size()));
        });
    }

    @Test
    void staysUpWhileRefreshesFailWithinMaxSnapshotAge() {
        // given
        given(client.fetchExitNodes())
                .willReturn(EXIT_LIST)
                .willThrow(new ResourceAccessException("Connection refused"));
        cache.refresh();
        now.set(FETCHED_AT.plus(REFRESH_INTERVAL));
        cache.refresh();
        now.set(FETCHED_AT.plus(MAX_SNAPSHOT_AGE));

        // when
        Health health = healthIndicator.health();

        // then
        assertSoftly(softly -> {
            softly.assertThat(health.getStatus()).isEqualTo(Status.UP);
            softly.assertThat(health.getDetails())
                    .containsOnly(entry("fetchedAt", FETCHED_AT), entry("addresses", EXIT_LIST.size()));
        });
    }

    @Test
    void reportsDownWithFetchTimeOnceExitListIsOlderThanMaxSnapshotAge() {
        // given
        given(client.fetchExitNodes()).willReturn(EXIT_LIST);
        cache.refresh();
        now.set(FETCHED_AT.plus(MAX_SNAPSHOT_AGE).plusMillis(1));

        // when
        Health health = healthIndicator.health();

        // then
        assertSoftly(softly -> {
            softly.assertThat(health.getStatus()).isEqualTo(Status.DOWN);
            softly.assertThat(health.getDetails()).containsOnly(
                    entry("reason", "Tor exit list is older than max-snapshot-age"),
                    entry("fetchedAt", FETCHED_AT));
        });
    }
}
