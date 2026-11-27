package io.github.pptobijas.torexitnodes.exitnode;

import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.EXIT_LIST_ADDRESSES;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.MAX_SNAPSHOT_AGE;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.REFRESH_INTERVAL;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.exitList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

import java.net.ConnectException;
import java.net.Inet4Address;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.stream.Stream;

import com.sun.net.httpserver.HttpHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.util.unit.DataSize;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

class ExitListClientTest {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration READ_TIMEOUT = Duration.ofMillis(200);
    private static final Duration TIMEOUT_TEST_LIMIT = Duration.ofSeconds(5);
    private static final DataSize DEFAULT_MAX_RESPONSE_SIZE = DataSize.ofMegabytes(1);
    private static final DataSize SMALL_MAX_RESPONSE_SIZE = DataSize.ofKilobytes(1);

    private static final String ERROR_PAGE_LINE = "upstream error page ";
    private static final String LARGE_ERROR_PAGE = ERROR_PAGE_LINE.repeat(100_000);
    private static final int MAX_EXPECTED_MESSAGE_LENGTH = 200;
    private static final long CHUNKED_RESPONSE = 0;
    private static final int PARTIAL_BODY_LENGTH = 64;

    private final StubExitListServer upstream = new StubExitListServer();

    @AfterEach
    void stopUpstream() {
        upstream.close();
    }

    @Test
    void fetchesLatestObservationOfEveryListedAddress() {
        // given
        upstream.respondWith(HttpStatus.OK, exitList());
        ExitListClient client = client();

        // when
        Map<Inet4Address, Instant> exitNodes = client.fetchExitNodes();

        // then
        assertThat(exitNodes).containsExactlyInAnyOrderEntriesOf(EXIT_LIST_ADDRESSES);
    }

    @ParameterizedTest(name = "HTTP {0}")
    @EnumSource(names = {"NOT_FOUND", "TOO_MANY_REQUESTS", "INTERNAL_SERVER_ERROR", "SERVICE_UNAVAILABLE"})
    void failsWithUpstreamStatusOnErrorResponse(HttpStatus status) {
        // given
        upstream.respondWith(status, "upstream error");
        ExitListClient client = client();

        // when / then
        assertThatExceptionOfType(RestClientResponseException.class)
                .isThrownBy(client::fetchExitNodes)
                .satisfies(exception -> assertThat(exception.getStatusCode()).isEqualTo(status));
    }

    @Test
    void failsWithoutBufferingBodyOfLargeErrorResponse() {
        // given
        upstream.respondWith(HttpStatus.INTERNAL_SERVER_ERROR, LARGE_ERROR_PAGE);
        ExitListClient client = clientWithMaxResponseSize(SMALL_MAX_RESPONSE_SIZE);

        // when
        RestClientResponseException exception =
                catchThrowableOfType(RestClientResponseException.class, client::fetchExitNodes);

        // then
        assertSoftly(softly -> {
            softly.assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            softly.assertThat(exception.getResponseBodyAsByteArray()).isEmpty();
            softly.assertThat(exception.getMessage())
                    .doesNotContain(ERROR_PAGE_LINE)
                    .hasSizeLessThan(MAX_EXPECTED_MESSAGE_LENGTH);
        });
    }

    @Test
    void failsWhenUpstreamRefusesConnection() {
        // given
        ExitListClient client = client();
        upstream.close();

        // when / then
        assertThatThrownBy(client::fetchExitNodes)
                .isInstanceOf(ResourceAccessException.class)
                .hasCauseInstanceOf(ConnectException.class);
    }

    @Test
    void failsWhenResponseDoesNotStartWithinReadTimeout() {
        // given
        HttpHandler acceptsRequestButNeverResponds = exchange -> {
        };
        upstream.respondWith(acceptsRequestButNeverResponds);
        ExitListClient client = client();

        // when
        Throwable failure = assertTimeoutPreemptively(TIMEOUT_TEST_LIMIT, () -> catchThrowable(client::fetchExitNodes));

        // then
        assertThat(failure)
                .isInstanceOf(ResourceAccessException.class)
                .hasCauseInstanceOf(HttpTimeoutException.class);
    }

    @Test
    void failsWhenResponseBodyStallsLongerThanReadTimeout() {
        // given
        HttpHandler sendsBeginningOfListThenStalls = exchange -> {
            exchange.sendResponseHeaders(HttpStatus.OK.value(), CHUNKED_RESPONSE);
            exchange.getResponseBody()
                    .write(exitList().substring(0, PARTIAL_BODY_LENGTH).getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
        };
        upstream.respondWith(sendsBeginningOfListThenStalls);
        ExitListClient client = client();

        // when
        Throwable failure = assertTimeoutPreemptively(TIMEOUT_TEST_LIMIT, () -> catchThrowable(client::fetchExitNodes));

        // then
        assertThat(failure).isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void rejectsBodyLargerThanMaxResponseSize() {
        // given
        String exitList = exitList();
        upstream.respondWith(HttpStatus.OK, exitList);
        ExitListClient client = clientWithMaxResponseSize(DataSize.ofBytes(utf8Length(exitList) - 1));

        // when / then
        assertThatThrownBy(client::fetchExitNodes)
                .isExactlyInstanceOf(RestClientException.class)
                .hasMessageContaining("max-response-size");
    }

    @Test
    void acceptsBodyOfExactlyMaxResponseSize() {
        // given
        String exitList = exitList();
        upstream.respondWith(HttpStatus.OK, exitList);
        ExitListClient client = clientWithMaxResponseSize(DataSize.ofBytes(utf8Length(exitList)));

        // when
        Map<Inet4Address, Instant> exitNodes = client.fetchExitNodes();

        // then
        assertThat(exitNodes).containsExactlyInAnyOrderEntriesOf(EXIT_LIST_ADDRESSES);
    }

    @ParameterizedTest
    @MethodSource("unusablePayloads")
    void rejectsUnusablePayloadServedWithSuccessStatus(String payload) {
        // given
        upstream.respondWith(HttpStatus.OK, payload);
        ExitListClient client = client();

        // when / then
        assertThatThrownBy(client::fetchExitNodes).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Arguments> unusablePayloads() {
        return Stream.of(
                argumentSet("empty body", ""),
                argumentSet("HTML page", """
                        <!DOCTYPE html>
                        <html><head><title>Maintenance</title></head><body>Back soon</body></html>
                        """));
    }

    private ExitListClient client() {
        return clientWithMaxResponseSize(DEFAULT_MAX_RESPONSE_SIZE);
    }

    private ExitListClient clientWithMaxResponseSize(DataSize maxResponseSize) {
        var properties = new ExitNodeProperties(
                upstream.url(), REFRESH_INTERVAL, MAX_SNAPSHOT_AGE, CONNECT_TIMEOUT, READ_TIMEOUT, maxResponseSize);
        return new ExitListClient(RestClient.builder(), properties);
    }

    private static long utf8Length(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
