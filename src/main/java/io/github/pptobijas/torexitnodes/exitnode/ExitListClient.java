package io.github.pptobijas.torexitnodes.exitnode;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
class ExitListClient {

    private static final int END_OF_STREAM = -1;

    private final RestClient restClient;
    private final int maxResponseBytes;

    ExitListClient(RestClient.Builder builder, ExitNodeProperties properties) {
        var settings = HttpClientSettings.defaults()
                .withTimeouts(properties.connectTimeout(), properties.readTimeout());
        this.restClient = builder
                .baseUrl(properties.sourceUrl())
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(settings))
                .build();
        this.maxResponseBytes = Math.toIntExact(properties.maxResponseSize().toBytes());
    }

    Map<Inet4Address, Instant> fetchExitNodes() {
        String payload = restClient.get().exchange((request, response) -> {
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw failureWithoutReadingBody(response);
            }
            InputStream bodyStream = response.getBody();
            byte[] body = bodyStream.readNBytes(maxResponseBytes);
            if (bodyStream.read() != END_OF_STREAM) {
                throw new RestClientException(
                        "Exit list exceeds max-response-size of %d bytes".formatted(maxResponseBytes));
            }
            return new String(body, StandardCharsets.UTF_8);
        });
        return ExitListParser.parse(payload);
    }

    private static RestClientResponseException failureWithoutReadingBody(ClientHttpResponse response)
            throws IOException {
        HttpStatusCode status = response.getStatusCode();
        return new RestClientResponseException("Exit list request failed with status " + status,
                status, response.getStatusText(), response.getHeaders(), null, null);
    }
}
