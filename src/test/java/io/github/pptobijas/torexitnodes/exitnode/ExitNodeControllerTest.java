package io.github.pptobijas.torexitnodes.exitnode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import java.net.Inet4Address;
import java.time.Instant;
import java.util.stream.Stream;

import io.github.pptobijas.torexitnodes.exitnode.ExitNodeLookup.Found;
import io.github.pptobijas.torexitnodes.exitnode.ExitNodeLookup.NotFound;
import io.github.pptobijas.torexitnodes.exitnode.ExitNodeLookup.Unavailable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@WebMvcTest(ExitNodeController.class)
class ExitNodeControllerTest {

    private static final String LOOKUP_PATH = "/{ip}";
    private static final Inet4Address ADDRESS = Inet4Address.ofLiteral("192.0.2.10");
    private static final Instant LAST_SEEN = Instant.parse("2026-11-26T17:45:31Z");

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private ExitNodeCache cache;

    @Test
    void returnsLastSeenTimeOfExitNodeAsJson() {
        // given
        given(cache.lookup(ADDRESS)).willReturn(new Found(LAST_SEEN));

        // when
        MvcTestResult result = mvc.get().uri(LOOKUP_PATH, ADDRESS.getHostAddress()).exchange();

        // then
        assertThat(result)
                .hasStatusOk()
                .hasContentType(MediaType.APPLICATION_JSON)
                .bodyJson().isStrictlyEqualTo("""
                        {"ip": "192.0.2.10", "lastSeenAt": "2026-11-26T17:45:31Z"}
                        """);
    }

    @Test
    void returnsEmptyNotFoundForAddressThatIsNotAnExitNode() {
        // given
        given(cache.lookup(ADDRESS)).willReturn(new NotFound());

        // when
        MvcTestResult result = mvc.get().uri(LOOKUP_PATH, ADDRESS.getHostAddress()).exchange();

        // then
        assertThat(result).hasStatus(HttpStatus.NOT_FOUND).body().isEmpty();
    }

    @Test
    void returnsServiceUnavailableWhenExitListIsUnavailable() {
        // given
        given(cache.lookup(ADDRESS)).willReturn(new Unavailable());

        // when
        MvcTestResult result = mvc.get().uri(LOOKUP_PATH, ADDRESS.getHostAddress()).exchange();

        // then
        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @ParameterizedTest
    @MethodSource("lookupOutcomes")
    void answersHeadWithStatusOfGet(ExitNodeLookup lookup, HttpStatus expectedStatus) {
        // given
        given(cache.lookup(ADDRESS)).willReturn(lookup);

        // when
        MvcTestResult result = mvc.head().uri(LOOKUP_PATH, ADDRESS.getHostAddress()).exchange();

        // then
        assertThat(result).hasStatus(expectedStatus);
    }

    static Stream<Arguments> lookupOutcomes() {
        return Stream.of(
                argumentSet("exit node", new Found(LAST_SEEN), HttpStatus.OK),
                argumentSet("not an exit node", new NotFound(), HttpStatus.NOT_FOUND),
                argumentSet("exit list unavailable", new Unavailable(), HttpStatus.SERVICE_UNAVAILABLE));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "1.2.3", "01.2.3.4", "256.0.0.1", " 192.0.2.10", "::1", "2001:db8::1", "::ffff:192.0.2.10",
            "localhost", "exit.example"})
    void rejectsMalformedAddressWithoutConsultingCache(String input) {
        // when
        MvcTestResult result = mvc.get().uri(LOOKUP_PATH, input).exchange();

        // then
        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        then(cache).should(never()).lookup(any());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void rejectsOtherMethodsAndAdvertisesGet(String method) {
        // when
        MvcTestResult result =
                mvc.method(HttpMethod.valueOf(method)).uri(LOOKUP_PATH, ADDRESS.getHostAddress()).exchange();

        // then
        assertThat(result)
                .hasStatus(HttpStatus.METHOD_NOT_ALLOWED)
                .hasHeader(HttpHeaders.ALLOW, HttpMethod.GET.name());
    }
}
