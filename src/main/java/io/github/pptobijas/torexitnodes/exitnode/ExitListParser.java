package io.github.pptobijas.torexitnodes.exitnode;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BinaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class ExitListParser {

    private static final Logger log = LoggerFactory.getLogger(ExitListParser.class);

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final String EXIT_ADDRESS_KEYWORD = "ExitAddress";
    private static final int KEYWORD_INDEX = 0;
    private static final int ADDRESS_INDEX = 1;
    private static final int DATE_INDEX = 2;
    private static final int TIME_INDEX = 3;
    private static final int RECORD_TOKEN_COUNT = 4;

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);
    private static final ZoneOffset TIMESTAMP_ZONE = ZoneOffset.UTC;

    private static final double MAX_MALFORMED_SHARE = 0.10;

    private ExitListParser() {
    }

    static Map<Inet4Address, Instant> parse(String payload) {
        List<String[]> records = payload.lines()
                .map(line -> WHITESPACE.split(line.strip()))
                .filter(tokens -> tokens[KEYWORD_INDEX].equals(EXIT_ADDRESS_KEYWORD))
                .filter(tokens -> !hasIpv6Address(tokens))
                .toList();
        List<ExitAddress> exitAddresses = records.stream()
                .map(ExitListParser::toExitAddress)
                .flatMap(Optional::stream)
                .toList();

        int malformed = records.size() - exitAddresses.size();
        if (exitAddresses.isEmpty()) {
            throw new IllegalArgumentException(
                    "Exit list contains no valid ExitAddress records (%d malformed)".formatted(malformed));
        }
        if (malformed > MAX_MALFORMED_SHARE * records.size()) {
            throw new IllegalArgumentException("Exit list rejected, %d of %d ExitAddress records are malformed"
                    .formatted(malformed, records.size()));
        }
        if (malformed > 0) {
            log.warn("Skipped {} of {} ExitAddress records as malformed", malformed, records.size());
        }

        return exitAddresses.stream().collect(Collectors.toUnmodifiableMap(
                ExitAddress::address, ExitAddress::observedAt, BinaryOperator.maxBy(Comparator.naturalOrder())));
    }

    private static boolean hasIpv6Address(String[] tokens) {
        if (tokens.length <= ADDRESS_INDEX) {
            return false;
        }
        try {
            Inet6Address.ofLiteral(tokens[ADDRESS_INDEX]);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Optional<ExitAddress> toExitAddress(String[] tokens) {
        if (tokens.length != RECORD_TOKEN_COUNT) {
            return Optional.empty();
        }
        try {
            Inet4Address address = Ipv4AddressConverter.parse(tokens[ADDRESS_INDEX]);
            LocalDate date = LocalDate.parse(tokens[DATE_INDEX], DATE_FORMAT);
            LocalTime time = LocalTime.parse(tokens[TIME_INDEX], TIME_FORMAT);
            Instant observedAt = date.atTime(time).toInstant(TIMESTAMP_ZONE);
            return Optional.of(new ExitAddress(address, observedAt));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private record ExitAddress(Inet4Address address, Instant observedAt) {
    }
}
