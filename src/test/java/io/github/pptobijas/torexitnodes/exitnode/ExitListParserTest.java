package io.github.pptobijas.torexitnodes.exitnode;

import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.EXIT_LIST_ADDRESSES;
import static io.github.pptobijas.torexitnodes.exitnode.ExitNodeFixtures.exitList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.net.Inet4Address;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class ExitListParserTest {

    private static final int VALID_RECORDS_FOR_TOLERATED_SHARE = 9;
    private static final int VALID_RECORDS_FOR_EXCESSIVE_SHARE = 8;

    private static final List<String> RECORDS_WITH_INVALID_IPV4_ADDRESS = List.of(
            "ExitAddress 198.51.100.256 2026-11-26 12:00:00",
            "ExitAddress 198.51.100 2026-11-26 12:00:00",
            "ExitAddress 198.51.100.007 2026-11-26 12:00:00",
            "ExitAddress exit.example 2026-11-26 12:00:00",
            "ExitAddress 198.51.100.7:80 2026-11-26 12:00:00");
    private static final List<String> RECORDS_WITH_INVALID_IPV6_LOOKALIKE = List.of(
            "ExitAddress zzzz::7 2026-11-26 12:00:00",
            "ExitAddress 2001:db8::7::2 2026-11-26 12:00:00",
            "ExitAddress 2001:db8::/32 2026-11-26 12:00:00");
    private static final List<String> RECORDS_WITH_INVALID_OR_TRUNCATED_TIMESTAMP = List.of(
            "ExitAddress 198.51.100.7 2026-02-30 12:00:00",
            "ExitAddress 198.51.100.7 2026-02-29 12:00:00",
            "ExitAddress 198.51.100.7 2026-13-01 12:00:00",
            "ExitAddress 198.51.100.7 2026-11-26 24:00:00",
            "ExitAddress 198.51.100.7 2026-11-26 12:60:00",
            "ExitAddress 198.51.100.7 2026-11-26 12:00:60",
            "ExitAddress 198.51.100.7 26-11-2026 12:00:00",
            "ExitAddress 198.51.100.7 2026-11-26 12:00",
            "ExitAddress 198.51.100.7 2026-11-26 12:00:00.250",
            "ExitAddress 198.51.100.7 2026-11-26 12:0");
    private static final List<String> RECORDS_WITH_WRONG_TOKEN_COUNT = List.of(
            "ExitAddress",
            "ExitAddress 198.51.100.7",
            "ExitAddress 198.51.100.7 2026-11-26",
            "ExitAddress 198.51.100.7 2026-11-26T12:00:00Z",
            "ExitAddress 198.51.100.7 2026-11-26 12:00:00 UTC");

    @Test
    void parsesLatestObservationOfEveryAddressInRepresentativeExitList() {
        // given
        String payload = exitList();

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes).containsExactlyInAnyOrderEntriesOf(EXIT_LIST_ADDRESSES);
    }

    @ParameterizedTest
    @MethodSource("lineSeparators")
    void parsesExitListRegardlessOfLineSeparator(String lineSeparator) {
        // given
        String payload = exitList().lines()
                .map(line -> line + lineSeparator)
                .collect(Collectors.joining());

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes).containsExactlyInAnyOrderEntriesOf(EXIT_LIST_ADDRESSES);
    }

    static Stream<Arguments> lineSeparators() {
        return Stream.of(argumentSet("LF", "\n"), argumentSet("CRLF", "\r\n"), argumentSet("CR", "\r"));
    }

    @Test
    void keepsLatestTimestampForDuplicateAddress() {
        // given
        String payload = """
                ExitNode 1111111111111111111111111111111111111111
                ExitAddress 192.0.2.10 2026-11-26 17:00:00
                ExitAddress 198.51.100.20 2026-11-26 09:00:00
                ExitNode 2222222222222222222222222222222222222222
                ExitAddress 192.0.2.10 2026-11-26 08:00:00
                ExitAddress 198.51.100.20 2026-11-26 18:00:00
                """;

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertSoftly(softly -> {
            softly.assertThat(exitNodes)
                    .as("latest observation listed first")
                    .containsEntry(Inet4Address.ofLiteral("192.0.2.10"), Instant.parse("2026-11-26T17:00:00Z"));
            softly.assertThat(exitNodes)
                    .as("latest observation listed last")
                    .containsEntry(Inet4Address.ofLiteral("198.51.100.20"), Instant.parse("2026-11-26T18:00:00Z"));
            softly.assertThat(exitNodes)
                    .as("one entry per address")
                    .hasSize(2);
        });
    }

    @Test
    void collapsesRepeatedIdenticalRecord() {
        // given
        String payload = """
                ExitAddress 192.0.2.10 2026-11-26 17:45:31
                ExitAddress 192.0.2.10 2026-11-26 17:45:31
                """;

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes)
                .containsOnly(entry(Inet4Address.ofLiteral("192.0.2.10"), Instant.parse("2026-11-26T17:45:31Z")));
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "2026-11-26 17:45:31, 2026-11-26T17:45:31Z",
            "2026-01-01 00:00:00, 2026-01-01T00:00:00Z",
            "2026-12-31 23:59:59, 2026-12-31T23:59:59Z",
            "2028-02-29 12:00:00, 2028-02-29T12:00:00Z"
    })
    void readsTimestampAsUtc(String timestamp, Instant expectedObservation) {
        // given
        String payload = "ExitAddress 192.0.2.10 " + timestamp;

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes).containsOnly(entry(Inet4Address.ofLiteral("192.0.2.10"), expectedObservation));
    }

    @Test
    void ignoresBlankLines() {
        // given
        String payload = """

                ExitNode 1111111111111111111111111111111111111111
                ExitAddress 192.0.2.10 2026-11-26 17:45:31
                \s\s
                \t
                ExitNode 2222222222222222222222222222222222222222

                ExitAddress 198.51.100.20 2026-11-26 16:05:12


                """;

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes).containsExactlyInAnyOrderEntriesOf(Map.of(
                Inet4Address.ofLiteral("192.0.2.10"), Instant.parse("2026-11-26T17:45:31Z"),
                Inet4Address.ofLiteral("198.51.100.20"), Instant.parse("2026-11-26T16:05:12Z")));
    }

    @Test
    void ignoresTypeHeaderAndUnknownKeywords() {
        // given
        String payload = """
                @type tordnsel 1.0
                Downloaded 2026-11-26 17:50:02
                ExitNode 1111111111111111111111111111111111111111
                Published 2026-11-26 09:12:44
                LastStatus 2026-11-26 17:00:00
                Contact operator at exit dot example
                FutureKeyword 192.0.2.99 2026-11-26 17:00:00
                ExitAddress 192.0.2.10 2026-11-26 17:45:31
                """;

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes)
                .containsOnly(entry(Inet4Address.ofLiteral("192.0.2.10"), Instant.parse("2026-11-26T17:45:31Z")));
    }

    @Test
    void toleratesExtraWhitespaceAroundAndBetweenTokens() {
        // given
        String payload = "  ExitAddress\t192.0.2.10   2026-11-26 \t17:45:31  \n";

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes)
                .containsOnly(entry(Inet4Address.ofLiteral("192.0.2.10"), Instant.parse("2026-11-26T17:45:31Z")));
    }

    @Test
    void ignoresIpv6ExitAddressesInsteadOfCountingThemAsMalformed() {
        // given
        String payload = """
                ExitNode 1111111111111111111111111111111111111111
                ExitAddress 192.0.2.10 2026-11-26 17:45:31
                ExitAddress 2001:db8::10 2026-11-26 17:45:31
                ExitNode 2222222222222222222222222222222222222222
                ExitAddress 198.51.100.20 2026-11-26 16:05:12
                ExitAddress [2001:db8::20] 2026-11-26 16:05:12
                ExitNode 3333333333333333333333333333333333333333
                ExitAddress 203.0.113.40 2026-11-26 12:24:09
                ExitAddress ::ffff:203.0.113.30 2026-11-26 12:24:09
                ExitAddress :: 2026-11-26 12:24:09
                """;

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes).containsExactlyInAnyOrderEntriesOf(Map.of(
                Inet4Address.ofLiteral("192.0.2.10"), Instant.parse("2026-11-26T17:45:31Z"),
                Inet4Address.ofLiteral("198.51.100.20"), Instant.parse("2026-11-26T16:05:12Z"),
                Inet4Address.ofLiteral("203.0.113.40"), Instant.parse("2026-11-26T12:24:09Z")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedRecordExamples")
    void skipsIsolatedMalformedRecord(String malformedRecord) {
        // given
        String payload = validRecordsOfDistinctAddresses(VALID_RECORDS_FOR_TOLERATED_SHARE) + malformedRecord + "\n";

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertSoftly(softly -> {
            softly.assertThat(exitNodes).hasSize(VALID_RECORDS_FOR_TOLERATED_SHARE);
            softly.assertThat(exitNodes).doesNotContainKey(Inet4Address.ofLiteral("198.51.100.7"));
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedRecordExamples")
    void countsMalformedRecordTowardsRejectionThreshold(String malformedRecord) {
        // given
        String payload = validRecordsOfDistinctAddresses(VALID_RECORDS_FOR_EXCESSIVE_SHARE) + malformedRecord + "\n";

        // when / then
        assertThatThrownBy(() -> ExitListParser.parse(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<String> malformedRecordExamples() {
        return Stream.of(RECORDS_WITH_INVALID_IPV4_ADDRESS, RECORDS_WITH_INVALID_IPV6_LOOKALIKE,
                        RECORDS_WITH_INVALID_OR_TRUNCATED_TIMESTAMP, RECORDS_WITH_WRONG_TOKEN_COUNT)
                .flatMap(List::stream);
    }

    @ParameterizedTest(name = "{1} of {0} records malformed")
    @MethodSource("toleratedMalformedShares")
    void acceptsExitListWithAtMostTenPercentMalformedRecords(int recordCount, int malformedCount) {
        // given
        int validCount = recordCount - malformedCount;
        String payload = validRecordsOfDistinctAddresses(validCount) + recordsWithNonexistentDate(malformedCount);

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes).hasSize(validCount);
    }

    static Stream<Arguments> toleratedMalformedShares() {
        return Stream.of(arguments(10, 1), arguments(20, 2), arguments(100, 10), arguments(200, 1));
    }

    @ParameterizedTest(name = "{1} of {0} records malformed")
    @MethodSource("excessiveMalformedShares")
    void rejectsExitListWithMoreThanTenPercentMalformedRecords(int recordCount, int malformedCount) {
        // given
        String payload = validRecordsOfDistinctAddresses(recordCount - malformedCount)
                + recordsWithNonexistentDate(malformedCount);

        // when / then
        assertThatThrownBy(() -> ExitListParser.parse(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Arguments> excessiveMalformedShares() {
        return Stream.of(arguments(9, 1), arguments(19, 2), arguments(100, 11), arguments(2, 1));
    }

    @ParameterizedTest
    @MethodSource("payloadsWithoutValidRecords")
    void rejectsPayloadWithoutValidRecords(String payload) {
        // when / then
        assertThatThrownBy(() -> ExitListParser.parse(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Arguments> payloadsWithoutValidRecords() {
        return Stream.of(
                argumentSet("empty", ""),
                argumentSet("blank", " \n\t\n\r\n"),
                argumentSet("HTML error page", """
                        <!DOCTYPE html>
                        <html>
                        <head><title>503 Service Temporarily Unavailable</title></head>
                        <body><h1>Service Temporarily Unavailable</h1></body>
                        </html>
                        """),
                argumentSet("JSON", """
                        {"error": "rate limited"}
                        """),
                argumentSet("node metadata without ExitAddress records", """
                        ExitNode 1111111111111111111111111111111111111111
                        Published 2026-11-26 09:12:44
                        LastStatus 2026-11-26 17:00:00
                        """),
                argumentSet("only malformed ExitAddress records", """
                        ExitAddress 192.0.2.300 2026-11-26 17:45:31
                        ExitAddress 192.0.2.10 yesterday
                        """),
                argumentSet("only IPv6 ExitAddress records", """
                        ExitNode 1111111111111111111111111111111111111111
                        ExitAddress 2001:db8::10 2026-11-26 17:45:31
                        ExitAddress [2001:db8::20] 2026-11-26 16:05:12
                        """));
    }

    @Test
    void returnsUnmodifiableMap() {
        // given
        String payload = exitList();

        // when
        Map<Inet4Address, Instant> exitNodes = ExitListParser.parse(payload);

        // then
        assertThat(exitNodes).isUnmodifiable();
    }

    private static String validRecordsOfDistinctAddresses(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(i -> "ExitAddress 192.0.2.%d 2026-11-26 12:00:00\n".formatted(i))
                .collect(Collectors.joining());
    }

    private static String recordsWithNonexistentDate(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(i -> "ExitAddress 198.51.100.%d 2026-02-30 12:00:00\n".formatted(i))
                .collect(Collectors.joining());
    }
}
