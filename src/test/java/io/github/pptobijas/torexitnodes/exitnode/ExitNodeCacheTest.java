package io.github.pptobijas.torexitnodes.exitnode;

import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.MAX_SNAPSHOT_AGE;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.REFRESH_INTERVAL;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.SOURCE_URL;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.properties;
import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.net.ConnectException;
import java.net.Inet4Address;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import io.github.pptobijas.torexitnodes.exitnode.ExitNodeLookup.Found;
import io.github.pptobijas.torexitnodes.exitnode.ExitNodeLookup.NotFound;
import io.github.pptobijas.torexitnodes.exitnode.ExitNodeLookup.Unavailable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.event.Level;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@ExtendWith(MockitoExtension.class)
class ExitNodeCacheTest {

    private static final ExitNodeProperties PROPERTIES = properties(SOURCE_URL);

    private static final Instant FIRST_REFRESH = Instant.parse("2026-11-26T18:00:00Z");

    private static final Inet4Address EXIT_ADDRESS = Inet4Address.ofLiteral("192.0.2.10");
    private static final Instant EXIT_ADDRESS_LAST_SEEN = Instant.parse("2026-11-26T17:45:31Z");
    private static final Map<Inet4Address, Instant> EXIT_LIST = Map.of(EXIT_ADDRESS, EXIT_ADDRESS_LAST_SEEN);
    private static final Inet4Address UNLISTED_ADDRESS = Inet4Address.ofLiteral("203.0.113.99");

    private static final String TIMEOUT_MESSAGE = "Request cancelled";
    private static final String TIMEOUT_CAUSE = HttpTimeoutException.class.getName() + ": " + TIMEOUT_MESSAGE;
    private static final String STACK_TRACE_INDENT = "\t";
    private static final String STACK_FRAME_PREFIX = STACK_TRACE_INDENT + "at ";

    private final AtomicReference<Instant> now = new AtomicReference<>(FIRST_REFRESH);

    @Mock
    private ExitListClient client;

    private ExitNodeCache cache;

    @BeforeEach
    void createCache() {
        cache = new ExitNodeCache(client, PROPERTIES, now::get);
    }

    @Test
    void reportsListedAddressWithUpstreamLastSeenTimeRatherThanRefreshTime() {
        // given
        given(client.fetchExitNodes()).willReturn(EXIT_LIST);
        cache.refresh();

        // when
        ExitNodeLookup lookup = cache.lookup(EXIT_ADDRESS);

        // then
        assertThat(lookup).isEqualTo(new Found(EXIT_ADDRESS_LAST_SEEN));
    }

    @Test
    void reportsUnlistedAddressAsNotFound() {
        // given
        given(client.fetchExitNodes()).willReturn(EXIT_LIST);
        cache.refresh();

        // when
        ExitNodeLookup lookup = cache.lookup(UNLISTED_ADDRESS);

        // then
        assertThat(lookup).isEqualTo(new NotFound());
    }

    @Test
    void reportsUnavailableBeforeFirstRefreshWithoutContactingUpstream() {
        // when
        ExitNodeLookup lookup = cache.lookup(EXIT_ADDRESS);

        // then
        assertThat(lookup).isEqualTo(new Unavailable());
        then(client).shouldHaveNoInteractions();
    }

    @Test
    void reportsUnavailableWhenInitialRefreshFails() {
        // given
        given(client.fetchExitNodes()).willThrow(readTimeoutFailure());
        cache.refresh();

        // when
        ExitNodeLookup lookup = cache.lookup(EXIT_ADDRESS);

        // then
        assertThat(lookup).isEqualTo(new Unavailable());
    }

    @Test
    void recoversWhenRefreshSucceedsAfterInitialFailure() {
        // given
        given(client.fetchExitNodes())
                .willThrow(readTimeoutFailure())
                .willReturn(EXIT_LIST);
        cache.refresh();
        now.set(FIRST_REFRESH.plus(REFRESH_INTERVAL));

        // when
        cache.refresh();

        // then
        assertThat(cache.lookup(EXIT_ADDRESS)).isEqualTo(new Found(EXIT_ADDRESS_LAST_SEEN));
    }

    @Test
    void keepsServingPreviousSnapshotWhenRefreshFails() {
        // given
        given(client.fetchExitNodes())
                .willReturn(EXIT_LIST)
                .willThrow(readTimeoutFailure());
        cache.refresh();
        now.set(FIRST_REFRESH.plus(REFRESH_INTERVAL));

        // when
        cache.refresh();

        // then
        assertThat(cache.lookup(EXIT_ADDRESS)).isEqualTo(new Found(EXIT_ADDRESS_LAST_SEEN));
    }

    @ParameterizedTest(name = "{0} after refresh")
    @ValueSource(strings = {"PT0S", "PT1H59M59S", "PT2H"})
    void servesSnapshotUntilItIsOlderThanMaxSnapshotAge(Duration snapshotAge) {
        // given
        given(client.fetchExitNodes()).willReturn(EXIT_LIST);
        cache.refresh();
        now.set(FIRST_REFRESH.plus(snapshotAge));

        // when
        ExitNodeLookup lookup = cache.lookup(EXIT_ADDRESS);

        // then
        assertThat(lookup).isEqualTo(new Found(EXIT_ADDRESS_LAST_SEEN));
    }

    @ParameterizedTest(name = "{0} after refresh")
    @ValueSource(strings = {"PT2H0.001S", "PT3H", "P7D"})
    void reportsUnavailableOnceSnapshotIsOlderThanMaxSnapshotAge(Duration snapshotAge) {
        // given
        given(client.fetchExitNodes()).willReturn(EXIT_LIST);
        cache.refresh();
        now.set(FIRST_REFRESH.plus(snapshotAge));

        // when
        ExitNodeLookup lookup = cache.lookup(EXIT_ADDRESS);

        // then
        assertThat(lookup).isEqualTo(new Unavailable());
    }

    @Test
    void failedRefreshDoesNotExtendSnapshotLifetime() {
        // given
        given(client.fetchExitNodes())
                .willReturn(EXIT_LIST)
                .willThrow(readTimeoutFailure());
        cache.refresh();
        now.set(FIRST_REFRESH.plus(REFRESH_INTERVAL));
        cache.refresh();
        now.set(FIRST_REFRESH.plus(MAX_SNAPSHOT_AGE).plusMillis(1));

        // when
        ExitNodeLookup lookup = cache.lookup(EXIT_ADDRESS);

        // then
        assertThat(lookup).isEqualTo(new Unavailable());
    }

    @Test
    void replacesWholeSnapshotOnSuccessfulRefresh() {
        // given
        Inet4Address delisted = Inet4Address.ofLiteral("192.0.2.10");
        Inet4Address relisted = Inet4Address.ofLiteral("198.51.100.20");
        Inet4Address newlyListed = Inet4Address.ofLiteral("203.0.113.30");
        Instant relistedObservation = Instant.parse("2026-11-26T18:05:00Z");
        Instant newlyListedObservation = Instant.parse("2026-11-26T18:10:00Z");
        given(client.fetchExitNodes())
                .willReturn(Map.of(
                        delisted, Instant.parse("2026-11-26T17:40:00Z"),
                        relisted, Instant.parse("2026-11-26T17:50:00Z")))
                .willReturn(Map.of(relisted, relistedObservation, newlyListed, newlyListedObservation));
        cache.refresh();
        now.set(FIRST_REFRESH.plus(REFRESH_INTERVAL));

        // when
        cache.refresh();

        // then
        assertSoftly(softly -> {
            softly.assertThat(cache.lookup(delisted))
                    .as("address missing from the new list")
                    .isEqualTo(new NotFound());
            softly.assertThat(cache.lookup(relisted))
                    .as("address listed again with a newer observation")
                    .isEqualTo(new Found(relistedObservation));
            softly.assertThat(cache.lookup(newlyListed))
                    .as("address added by the new list")
                    .isEqualTo(new Found(newlyListedObservation));
        });
    }

    @Test
    void recoversWhenRefreshSucceedsAfterSnapshotExpired() {
        // given
        Instant newerObservation = Instant.parse("2026-11-26T20:55:00Z");
        given(client.fetchExitNodes())
                .willReturn(EXIT_LIST)
                .willReturn(Map.of(EXIT_ADDRESS, newerObservation));
        cache.refresh();
        now.set(FIRST_REFRESH.plus(MAX_SNAPSHOT_AGE).plus(REFRESH_INTERVAL));

        // when
        cache.refresh();

        // then
        assertThat(cache.lookup(EXIT_ADDRESS)).isEqualTo(new Found(newerObservation));
    }

    @Test
    void isolatesPublishedSnapshotFromLaterChangesToFetchedMap() {
        // given
        Map<Inet4Address, Instant> fetched = new HashMap<>(EXIT_LIST);
        given(client.fetchExitNodes()).willReturn(fetched);
        cache.refresh();

        // when
        fetched.clear();

        // then
        assertThat(cache.lookup(EXIT_ADDRESS)).isEqualTo(new Found(EXIT_ADDRESS_LAST_SEEN));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "0.0.0.0", "127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.1.1", "224.0.0.1"})
    void reportsNonPublicAddressAsNotFoundEvenWithoutData(String address) {
        // when
        ExitNodeLookup lookup = cache.lookup(Inet4Address.ofLiteral(address));

        // then
        assertThat(lookup).isEqualTo(new NotFound());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"255.255.255.255", "100.64.0.1", "192.0.2.1", "240.0.0.1"})
    void treatsOtherSpecialPurposeAddressesAsOrdinaryLookups(String address) {
        // when
        ExitNodeLookup lookup = cache.lookup(Inet4Address.ofLiteral(address));

        // then
        assertThat(lookup).isEqualTo(new Unavailable());
    }

    @ParameterizedTest
    @MethodSource("refreshFailures")
    void neverPropagatesRefreshFailure(RuntimeException failure) {
        // given
        given(client.fetchExitNodes()).willThrow(failure);

        // when / then
        assertThatNoException().isThrownBy(cache::refresh);
    }

    static Stream<Arguments> refreshFailures() {
        return Stream.of(
                argumentSet("connection failure",
                        new ResourceAccessException("I/O error", new ConnectException("Connection refused"))),
                argumentSet("error status", new RestClientResponseException(
                        "Exit list request failed with status 503", HttpStatus.SERVICE_UNAVAILABLE,
                        "Service Unavailable", null, null, null)),
                argumentSet("oversized response",
                        new RestClientException("Exit list exceeds max-response-size of 5242880 bytes")),
                argumentSet("unusable payload",
                        new IllegalArgumentException("Exit list contains no valid ExitAddress records (0 malformed)")),
                argumentSet("unexpected bug", new NullPointerException()));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsFirstFailedRefreshWithSourceUrlAndCauseChain(CapturedOutput output) {
        // given
        given(client.fetchExitNodes()).willThrow(readTimeoutFailure());

        // when
        cache.refresh();

        // then
        assertSoftly(softly -> {
            softly.assertThat(cacheLogEvents(output.getAll()))
                    .singleElement(as(STRING))
                    .contains(Level.WARN.name())
                    .contains("Tor exit list refresh from " + SOURCE_URL + " failed")
                    .contains("last successful refresh: never");
            softly.assertThat(output.getAll())
                    .as("cause chain with stack trace")
                    .contains("Caused by: " + TIMEOUT_CAUSE)
                    .contains(STACK_FRAME_PREFIX);
        });
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsRepeatedFailedRefreshAsSingleLineWithRootCause(CapturedOutput output) {
        // given
        given(client.fetchExitNodes()).willThrow(readTimeoutFailure());
        cache.refresh();
        int outputLengthAfterFirstFailure = output.getAll().length();

        // when
        cache.refresh();

        // then
        String repeatedFailureOutput = output.getAll().substring(outputLengthAfterFirstFailure);
        assertSoftly(softly -> {
            softly.assertThat(cacheLogEvents(repeatedFailureOutput))
                    .singleElement(as(STRING))
                    .contains(Level.WARN.name())
                    .contains("Tor exit list refresh from " + SOURCE_URL + " failed again")
                    .contains(TIMEOUT_CAUSE);
            softly.assertThat(repeatedFailureOutput)
                    .as("no stack trace")
                    .doesNotContain(STACK_FRAME_PREFIX)
                    .doesNotContain("Caused by:");
        });
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsSourceUrlAndConnectFailureWhenRealClientCannotReachUpstream(CapturedOutput output) {
        // given
        URI unreachableUrl = closedLoopbackUrl();
        var properties = properties(unreachableUrl);
        var cacheWithRealClient =
                new ExitNodeCache(new ExitListClient(RestClient.builder(), properties), properties, now::get);

        // when
        cacheWithRealClient.refresh();

        // then
        assertSoftly(softly -> {
            softly.assertThat(cacheLogEvents(output.getAll()))
                    .singleElement(as(STRING))
                    .contains(Level.WARN.name())
                    .contains("Tor exit list refresh from " + unreachableUrl + " failed");
            softly.assertThat(output.getAll()).contains("Caused by: " + ConnectException.class.getName());
        });
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsRecoveryAfterFailedRefresh(CapturedOutput output) {
        // given
        given(client.fetchExitNodes())
                .willThrow(readTimeoutFailure())
                .willReturn(EXIT_LIST);
        cache.refresh();

        // when
        cache.refresh();

        // then
        assertThat(cacheLogEvents(output.getAll()))
                .last(as(STRING))
                .contains(Level.INFO.name())
                .contains("recovered");
    }

    private static ResourceAccessException readTimeoutFailure() {
        String message = "I/O error on GET request for \"" + SOURCE_URL + "\": " + TIMEOUT_MESSAGE;
        return new ResourceAccessException(message, new HttpTimeoutException(TIMEOUT_MESSAGE));
    }

    private static URI closedLoopbackUrl() {
        try (StubExitListServer upstream = new StubExitListServer()) {
            return upstream.url();
        }
    }

    private static List<String> cacheLogEvents(String output) {
        return output.lines()
                .filter(line -> line.contains(ExitNodeCache.class.getSimpleName()))
                .filter(line -> !line.startsWith(STACK_TRACE_INDENT))
                .toList();
    }
}
