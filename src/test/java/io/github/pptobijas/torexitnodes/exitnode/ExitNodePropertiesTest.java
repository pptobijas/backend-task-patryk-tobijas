package io.github.pptobijas.torexitnodes.exitnode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.util.unit.DataSize;

class ExitNodePropertiesTest {

    private static final String PREFIX = "tor.exit-nodes.";
    private static final String SOURCE_URL = "http://127.0.0.1:8080/exit-addresses";

    private static final String[] VALID_PROPERTIES = {
            PREFIX + "source-url=" + SOURCE_URL,
            PREFIX + "refresh-interval=15m",
            PREFIX + "max-snapshot-age=2h",
            PREFIX + "connect-timeout=500ms",
            PREFIX + "read-timeout=2s",
            PREFIX + "max-response-size=1MB"
    };

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfiguration.class);

    @Test
    void bindsConfiguredValues() {
        // given
        ApplicationContextRunner runner = contextRunner.withPropertyValues(VALID_PROPERTIES);

        // when / then
        runner.run(context -> {
            ExitNodeProperties properties = context.getBean(ExitNodeProperties.class);
            assertSoftly(softly -> {
                softly.assertThat(properties.sourceUrl()).isEqualTo(URI.create(SOURCE_URL));
                softly.assertThat(properties.refreshInterval()).isEqualTo(Duration.ofMinutes(15));
                softly.assertThat(properties.maxSnapshotAge()).isEqualTo(Duration.ofHours(2));
                softly.assertThat(properties.connectTimeout()).isEqualTo(Duration.ofMillis(500));
                softly.assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(2));
                softly.assertThat(properties.maxResponseSize()).isEqualTo(DataSize.ofMegabytes(1));
            });
        });
    }

    @Test
    void shipsValidDefaultsInApplicationYaml() {
        // given
        ApplicationContextRunner runner = contextRunner.withInitializer(new ConfigDataApplicationContextInitializer());

        // when / then
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            ExitNodeProperties properties = context.getBean(ExitNodeProperties.class);
            assertSoftly(softly -> {
                softly.assertThat(properties.sourceUrl())
                        .isEqualTo(URI.create("https://check.torproject.org/exit-addresses"));
                softly.assertThat(properties.refreshInterval()).isEqualTo(Duration.ofMinutes(15));
                softly.assertThat(properties.maxSnapshotAge()).isEqualTo(Duration.ofHours(2));
                softly.assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(3));
                softly.assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(10));
                softly.assertThat(properties.maxResponseSize()).isEqualTo(DataSize.ofMegabytes(5));
            });
        });
    }

    @Test
    void environmentVariablesOverrideDefaultsInApplicationYaml() {
        // given
        Map<String, Object> environmentVariables = Map.of(
                "TOR_EXIT_NODES_SOURCE_URL", SOURCE_URL,
                "TOR_EXIT_NODES_REFRESH_INTERVAL", "1m",
                "TOR_EXIT_NODES_MAX_RESPONSE_SIZE", "10MB");
        ApplicationContextRunner runner = contextRunner
                .withInitializer(context -> context.getEnvironment().getPropertySources().replace(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new SystemEnvironmentPropertySource(
                                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environmentVariables)))
                .withInitializer(new ConfigDataApplicationContextInitializer());

        // when / then
        runner.run(context -> {
            ExitNodeProperties properties = context.getBean(ExitNodeProperties.class);
            assertSoftly(softly -> {
                softly.assertThat(properties.sourceUrl()).isEqualTo(URI.create(SOURCE_URL));
                softly.assertThat(properties.refreshInterval()).isEqualTo(Duration.ofMinutes(1));
                softly.assertThat(properties.maxResponseSize()).isEqualTo(DataSize.ofMegabytes(10));
                softly.assertThat(properties.maxSnapshotAge()).as("not overridden").isEqualTo(Duration.ofHours(2));
            });
        });
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "max-snapshot-age=902501ms",
            "connect-timeout=1ms",
            "read-timeout=1ms",
            "max-response-size=1B",
            "max-response-size=2147483647B"
    })
    void acceptsValueAtBoundary(String override) {
        // given
        ApplicationContextRunner runner = contextRunner
                .withPropertyValues(VALID_PROPERTIES)
                .withPropertyValues(PREFIX + override);

        // when / then
        runner.run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            source-url=                        | source-url must be set to an absolute http or https URL
            source-url=/exit-addresses         | source-url must be set to an absolute http or https URL
            source-url=ftp://exit.example/list | source-url must be set to an absolute http or https URL
            source-url=file:///tmp/list        | source-url must be set to an absolute http or https URL
            source-url=http:exit-addresses     | source-url must be set to an absolute http or https URL
            refresh-interval=                  | refresh-interval must be set to a positive duration
            refresh-interval=0s                | refresh-interval must be set to a positive duration
            refresh-interval=-15m              | refresh-interval must be set to a positive duration
            max-snapshot-age=                  | max-snapshot-age must be set to a positive duration
            max-snapshot-age=0s                | max-snapshot-age must be set to a positive duration
            connect-timeout=                   | connect-timeout must be set to a positive duration
            connect-timeout=0ms                | connect-timeout must be set to a positive duration
            read-timeout=                      | read-timeout must be set to a positive duration
            read-timeout=-1s                   | read-timeout must be set to a positive duration
            max-response-size=                 | max-response-size must be set to a positive size smaller than 2GB
            max-response-size=0B               | max-response-size must be set to a positive size smaller than 2GB
            max-response-size=-1MB             | max-response-size must be set to a positive size smaller than 2GB
            max-response-size=2GB              | max-response-size must be set to a positive size smaller than 2GB
            """)
    void failsStartupOnInvalidValue(String override, String expectedMessage) {
        // given
        ApplicationContextRunner runner = contextRunner
                .withPropertyValues(VALID_PROPERTIES)
                .withPropertyValues(PREFIX + override);

        // when / then
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(expectedMessage));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "max-snapshot-age=901s,     PT15M1S,   PT15M2.5S",
            "max-snapshot-age=902500ms, PT15M2.5S, PT15M2.5S",
            "read-timeout=2h,           PT2H,      PT2H15M0.5S"
    })
    void failsStartupWhenMaxSnapshotAgeDoesNotExceedRefreshIntervalPlusTimeouts(
            String override, String maxSnapshotAge, String maxRefreshGap) {
        // given
        ApplicationContextRunner runner = contextRunner
                .withPropertyValues(VALID_PROPERTIES)
                .withPropertyValues(PREFIX + override);

        // when / then
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("max-snapshot-age (%s) must be longer than "
                        + "refresh-interval + connect-timeout + read-timeout (%s)", maxSnapshotAge, maxRefreshGap));
    }

    @Test
    void failsStartupWhenNothingIsConfigured() {
        // when / then
        contextRunner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .rootCause()
                .hasMessage("source-url must be set to an absolute http or https URL"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ExitNodeProperties.class)
    static class PropertiesConfiguration {
    }
}
