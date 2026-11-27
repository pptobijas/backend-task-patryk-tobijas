package io.github.pptobijas.torexitnodes.exitnode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

class Ipv4AddressConverterTest {

    static final List<String> OCTET_OUT_OF_RANGE = List.of("256.0.0.1", "192.0.2.256", "999.999.999.999");
    static final List<String> MISSING_EXTRA_OR_EMPTY_OCTETS =
            List.of("192.0.2", "192.0.2.1.7", "192.0.2.", ".192.0.2.1", "192..2.1", "192.0.2.1.");
    static final List<String> NEGATIVE_OCTET = List.of("-1.0.0.1", "192.0.2.-1");
    static final List<String> LEADING_ZEROS_READ_AS_OCTAL_BY_SOME_PARSERS =
            List.of("01.2.3.4", "192.0.2.01", "192.000.2.1", "00.0.0.0");
    static final List<String> SHORTENED_INTEGER_AND_HEX_FORMS_OF_LEGACY_INET_ATON =
            List.of("1.2.3", "1.2", "1", "16909060", "3221225985", "0x7f.0.0.1", "0x7f000001");
    static final List<String> IPV6_INCLUDING_IPV4_MAPPED_AND_COMPATIBLE =
            List.of("::1", "2001:db8::1", "::ffff:192.0.2.1", "::192.0.2.1", "[::1]");
    static final List<String> HOST_NAMES = List.of("localhost", "example.com", "exit.example");
    static final List<String> SURROUNDING_OR_INNER_WHITESPACE =
            List.of(" ", " 192.0.2.1", "192.0.2.1 ", "\t192.0.2.1", "192.0.2.1\n", "192.0.2. 1", "192 .0.2.1");
    static final List<String> CIDR_PORT_OR_SCOPE_SUFFIX =
            List.of("192.0.2.1/32", "192.0.2.0/24", "192.0.2.1:80", "192.0.2.1%eth0");
    static final List<String> OTHER_SEPARATORS_OR_FULL_WIDTH_DIGITS =
            List.of("192,0,2,1", "192:0:2:1", "１９２.0.2.1");

    private final Ipv4AddressConverter converter = new Ipv4AddressConverter();

    @ParameterizedTest(name = "accepts {0} ({5})")
    @CsvSource(textBlock = """
            192.0.2.1,       192,   0,   2,   1, documentation range
            0.0.0.0,           0,   0,   0,   0, unspecified and lowest address
            255.255.255.255, 255, 255, 255, 255, limited broadcast and highest address
            127.0.0.1,       127,   0,   0,   1, loopback
            10.0.0.1,         10,   0,   0,   1, private RFC 1918
            172.31.255.254,  172,  31, 255, 254, private RFC 1918
            192.168.0.1,     192, 168,   0,   1, private RFC 1918
            169.254.10.20,   169, 254,  10,  20, link-local
            224.0.0.251,     224,   0,   0, 251, multicast
            100.64.0.1,      100,  64,   0,   1, shared address space (CGNAT)
            240.0.0.1,       240,   0,   0,   1, reserved for future use
            """)
    void acceptsCanonicalDottedQuadIncludingNonPublicAddresses(
            String literal, int first, int second, int third, int fourth, String category) throws UnknownHostException {
        // given
        InetAddress expected =
                InetAddress.getByAddress(new byte[] {(byte) first, (byte) second, (byte) third, (byte) fourth});

        // when
        Inet4Address address = converter.convert(literal);

        // then
        assertThat(address).as(category).isEqualTo(expected);
    }

    @ParameterizedTest(name = "rejects {0}")
    @NullAndEmptySource
    @FieldSource({
            "OCTET_OUT_OF_RANGE", "MISSING_EXTRA_OR_EMPTY_OCTETS", "NEGATIVE_OCTET",
            "LEADING_ZEROS_READ_AS_OCTAL_BY_SOME_PARSERS", "SHORTENED_INTEGER_AND_HEX_FORMS_OF_LEGACY_INET_ATON",
            "IPV6_INCLUDING_IPV4_MAPPED_AND_COMPATIBLE", "HOST_NAMES", "SURROUNDING_OR_INNER_WHITESPACE",
            "CIDR_PORT_OR_SCOPE_SUFFIX", "OTHER_SEPARATORS_OR_FULL_WIDTH_DIGITS"
    })
    void rejectsAnythingButCanonicalDottedQuad(String input) {
        // when / then
        assertThatThrownBy(() -> converter.convert(input))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
