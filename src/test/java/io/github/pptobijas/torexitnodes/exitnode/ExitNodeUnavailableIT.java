package io.github.pptobijas.torexitnodes.exitnode;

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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@DirtiesContext
class ExitNodeUnavailableIT {

    private static final Duration AWAIT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private static final String PUBLIC_ADDRESS_PATH = "/192.0.2.10";
    private static final String NON_PUBLIC_ADDRESS_PATH = "/127.0.0.1";

    private static final String LIVENESS_PATH = "/actuator/health/liveness";
    private static final String READINESS_PATH = "/actuator/health/readiness";
    private static final String HEALTH_PATH = "/actuator/health";
    private static final String STATUS_FIELD = "$.status";
    private static final String EXIT_NODE_STATUS_FIELD = "$.components.exitNode.status";
    private static final String EXIT_NODE_REASON_FIELD = "$.components.exitNode.details.reason";

    private static final StubExitListServer upstream = new StubExitListServer();
    private static final HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    static {
        upstream.respondWith(HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE.getReasonPhrase());
    }

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void exitNodeProperties(DynamicPropertyRegistry registry) {
        registry.add("tor.exit-nodes.source-url", () -> upstream.url().toString());
    }

    @AfterAll
    static void stopUpstream() {
        upstream.close();
    }

    @BeforeEach
    void awaitInitialRefreshAttempt() {
        await().atMost(AWAIT_TIMEOUT).until(() -> upstream.requestCount() > 0);
    }

    @Test
    void answersLookupsWithServiceUnavailable() throws Exception {
        // when
        HttpResponse<String> get = get(PUBLIC_ADDRESS_PATH);
        RawHeadResponse head = RawHeadResponse.send(port, PUBLIC_ADDRESS_PATH);

        // then
        assertSoftly(softly -> {
            softly.assertThat(get.statusCode()).as("GET status").isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
            softly.assertThat(jsonPath(get, STATUS_FIELD))
                    .as("GET error body status")
                    .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
            softly.assertThat(head.status()).as("HEAD status").isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            softly.assertThat(head.afterHeaders()).as("HEAD body").isEmpty();
        });
    }

    @Test
    void answersNonPublicAddressWithEmptyNotFoundEvenWithoutExitList() throws Exception {
        // when
        HttpResponse<String> response = get(NON_PUBLIC_ADDRESS_PATH);

        // then
        assertSoftly(softly -> {
            softly.assertThat(response.statusCode()).isEqualTo(HttpStatus.NOT_FOUND.value());
            softly.assertThat(response.body()).isEmpty();
        });
    }

    @Test
    void keepsProbesUpButReportsExitListHealthDown() throws Exception {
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
            softly.assertThat(health.statusCode())
                    .as("health status")
                    .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
            softly.assertThat(jsonPath(health, STATUS_FIELD)).as("health").isEqualTo(Status.DOWN.getCode());
            softly.assertThat(jsonPath(health, EXIT_NODE_STATUS_FIELD))
                    .as("exitNode")
                    .isEqualTo(Status.DOWN.getCode());
            softly.assertThat(jsonPath(health, EXIT_NODE_REASON_FIELD))
                    .as("exitNode reason")
                    .isEqualTo("Tor exit list not loaded yet");
        });
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .GET()
                .timeout(REQUEST_TIMEOUT)
                .build();
        return httpClient.send(request, BodyHandlers.ofString());
    }

    private static Object jsonPath(HttpResponse<String> response, String path) {
        return JsonPath.read(response.body(), path);
    }
}
