package io.github.pptobijas.torexitnodes.exitnode;

import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.EXIT_LIST_ADDRESSES;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.exitList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@DirtiesContext
class ExitNodeApplicationIT {

    private static final Duration AWAIT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final String FAST_REFRESH_INTERVAL = "200ms";
    private static final String MAX_SNAPSHOT_AGE = "1h";

    private static final String EXIT_ADDRESS = "203.0.113.30";
    private static final String UNLISTED_ADDRESS = "192.0.2.99";
    private static final String ADDRESS_LISTED_ONLY_BY_FIXTURE = "192.0.2.10";
    private static final String ADDRESS_LISTED_ONLY_BY_NEWER_LIST = "198.51.100.99";

    private static final String LIVENESS_PATH = "/actuator/health/liveness";
    private static final String READINESS_PATH = "/actuator/health/readiness";
    private static final String HEALTH_PATH = "/actuator/health";
    private static final String STATUS_FIELD = "$.status";
    private static final String COMPONENTS_FIELD = "$.components";
    private static final String EXIT_NODE_STATUS_FIELD = "$.components.exitNode.status";
    private static final String EXIT_NODE_ADDRESSES_FIELD = "$.components.exitNode.details.addresses";

    private static final String NEWER_EXIT_LIST = """
            ExitNode 6666666666666666666666666666666666666666
            Published 2026-11-26 18:02:11
            LastStatus 2026-11-26 18:00:00
            ExitAddress 198.51.100.99 2026-11-26 18:20:05
            ExitNode 5555555555555555555555555555555555555555
            Published 2026-11-26 14:02:36
            LastStatus 2026-11-26 18:00:00
            ExitAddress 203.0.113.30 2026-11-26 18:15:00
            """;

    private static final StubExitListServer upstream = new StubExitListServer();
    private static final HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    static {
        upstream.respondWith(HttpStatus.OK, exitList());
    }

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void exitNodeProperties(DynamicPropertyRegistry registry) {
        registry.add("tor.exit-nodes.source-url", () -> upstream.url().toString());
        registry.add("tor.exit-nodes.refresh-interval", () -> FAST_REFRESH_INTERVAL);
        registry.add("tor.exit-nodes.max-snapshot-age", () -> MAX_SNAPSHOT_AGE);
    }

    @AfterAll
    static void stopUpstream() {
        upstream.close();
    }

    @Test
    void servesLatestUpstreamObservationOfExitNodeAsJson() throws Exception {
        // given
        givenUpstreamServesFixture();

        // when
        HttpResponse<String> response = lookup(EXIT_ADDRESS);

        // then
        assertSoftly(softly -> {
            softly.assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
            softly.assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE))
                    .hasValue(MediaType.APPLICATION_JSON_VALUE);
            softly.assertThat(response.body())
                    .isEqualTo("{\"ip\":\"203.0.113.30\",\"lastSeenAt\":\"2026-11-26T17:30:00Z\"}");
        });
    }

    @Test
    void answersHeadWithStatusAndNoBodyOnTheWire() throws Exception {
        // given
        givenUpstreamServesFixture();

        // when
        RawHeadResponse exitNode = RawHeadResponse.send(port, lookupPath(EXIT_ADDRESS));
        RawHeadResponse unlisted = RawHeadResponse.send(port, lookupPath(UNLISTED_ADDRESS));

        // then
        assertSoftly(softly -> {
            softly.assertThat(exitNode.status()).as("exit node status").isEqualTo(HttpStatus.OK);
            softly.assertThat(exitNode.afterHeaders()).as("exit node body").isEmpty();
            softly.assertThat(unlisted.status()).as("unlisted address status").isEqualTo(HttpStatus.NOT_FOUND);
            softly.assertThat(unlisted.afterHeaders()).as("unlisted address body").isEmpty();
        });
    }

    @Test
    void answersUnlistedAddressWithEmptyNotFound() throws Exception {
        // given
        givenUpstreamServesFixture();

        // when
        HttpResponse<String> response = lookup(UNLISTED_ADDRESS);

        // then
        assertSoftly(softly -> {
            softly.assertThat(response.statusCode()).isEqualTo(HttpStatus.NOT_FOUND.value());
            softly.assertThat(response.body()).isEmpty();
        });
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"192.0.2", "01.2.3.4", "::1", "localhost"})
    void rejectsMalformedAddressWithBadRequest(String address) throws Exception {
        // when
        HttpResponse<String> response = lookup(address);

        // then
        assertThat(response.statusCode()).isEqualTo(HttpStatus.BAD_REQUEST.value());
    }

    @Test
    void reportsProbesAndExitListHealthAsUp() throws Exception {
        // given
        givenUpstreamServesFixture();

        // when
        HttpResponse<String> liveness = get(LIVENESS_PATH);
        HttpResponse<String> readiness = get(READINESS_PATH);
        HttpResponse<String> health = get(HEALTH_PATH);

        // then
        assertSoftly(softly -> {
            softly.assertThat(liveness.statusCode()).as("liveness status").isEqualTo(HttpStatus.OK.value());
            softly.assertThat(jsonPath(liveness, STATUS_FIELD)).as("liveness").isEqualTo(Status.UP.getCode());
            softly.assertThat(readiness.statusCode()).as("readiness status").isEqualTo(HttpStatus.OK.value());
            softly.assertThat(jsonPath(readiness, STATUS_FIELD)).as("readiness").isEqualTo(Status.UP.getCode());
            softly.assertThat(health.statusCode()).as("health status").isEqualTo(HttpStatus.OK.value());
            softly.assertThat(jsonPath(health, EXIT_NODE_STATUS_FIELD)).as("exitNode").isEqualTo(Status.UP.getCode());
            softly.assertThat(jsonPath(health, EXIT_NODE_ADDRESSES_FIELD))
                    .as("exitNode addresses")
                    .isEqualTo(EXIT_LIST_ADDRESSES.size());
            softly.assertThat(jsonPath(health, COMPONENTS_FIELD))
                    .as("disabled health indicators")
                    .asInstanceOf(InstanceOfAssertFactories.MAP)
                    .doesNotContainKeys("diskSpace", "ssl");
        });
    }

    @Test
    void keepsServingLastGoodExitListWhileUpstreamFails() throws Exception {
        // given
        givenUpstreamServesFixture();

        // when
        upstream.respondWith(HttpStatus.INTERNAL_SERVER_ERROR, "upstream failure");
        awaitNextRefreshCompleted();

        // then
        HttpResponse<String> lookup = lookup(ADDRESS_LISTED_ONLY_BY_FIXTURE);
        HttpResponse<String> liveness = get(LIVENESS_PATH);
        HttpResponse<String> health = get(HEALTH_PATH);
        assertSoftly(softly -> {
            softly.assertThat(lookup.statusCode()).as("lookup status").isEqualTo(HttpStatus.OK.value());
            softly.assertThat(lookup.body())
                    .as("lookup body")
                    .isEqualTo("{\"ip\":\"192.0.2.10\",\"lastSeenAt\":\"2026-11-26T17:45:31Z\"}");
            softly.assertThat(liveness.statusCode()).as("liveness status").isEqualTo(HttpStatus.OK.value());
            softly.assertThat(jsonPath(health, EXIT_NODE_STATUS_FIELD)).as("exitNode").isEqualTo(Status.UP.getCode());
        });
    }

    @Test
    void dropsAddressesMissingFromNewerExitList() {
        // given
        givenUpstreamServesFixture();

        // when
        upstream.respondWith(HttpStatus.OK, NEWER_EXIT_LIST);

        // then
        await().atMost(AWAIT_TIMEOUT).untilAsserted(() -> {
            HttpResponse<String> dropped = lookup(ADDRESS_LISTED_ONLY_BY_FIXTURE);
            HttpResponse<String> added = lookup(ADDRESS_LISTED_ONLY_BY_NEWER_LIST);
            assertSoftly(softly -> {
                softly.assertThat(dropped.statusCode())
                        .as("dropped address status")
                        .isEqualTo(HttpStatus.NOT_FOUND.value());
                softly.assertThat(added.statusCode()).as("added address status").isEqualTo(HttpStatus.OK.value());
                softly.assertThat(added.body())
                        .as("added address body")
                        .isEqualTo("{\"ip\":\"198.51.100.99\",\"lastSeenAt\":\"2026-11-26T18:20:05Z\"}");
            });
        });
    }

    private void givenUpstreamServesFixture() {
        upstream.respondWith(HttpStatus.OK, exitList());
        await().atMost(AWAIT_TIMEOUT).untilAsserted(
                () -> assertThat(lookup(ADDRESS_LISTED_ONLY_BY_FIXTURE).statusCode()).isEqualTo(HttpStatus.OK.value()));
    }

    private void awaitNextRefreshCompleted() {
        int nextRefresh = upstream.requestCount() + 1;
        await().atMost(AWAIT_TIMEOUT).until(() -> upstream.requestCount() > nextRefresh);
    }

    private HttpResponse<String> lookup(String address) throws IOException, InterruptedException {
        return get(lookupPath(address));
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .GET()
                .timeout(REQUEST_TIMEOUT)
                .build();
        return httpClient.send(request, BodyHandlers.ofString());
    }

    private static String lookupPath(String address) {
        return "/" + address;
    }

    private static Object jsonPath(HttpResponse<String> response, String path) {
        return JsonPath.read(response.body(), path);
    }
}
