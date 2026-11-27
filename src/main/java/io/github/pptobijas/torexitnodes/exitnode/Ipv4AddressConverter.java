package io.github.pptobijas.torexitnodes.exitnode;

import java.net.Inet4Address;
import java.util.Optional;

import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

@Component
class Ipv4AddressConverter implements Converter<String, Inet4Address> {

    @Override
    public Inet4Address convert(String source) {
        return parse(source);
    }

    static Inet4Address parse(String literal) {
        return Optional.ofNullable(literal)
                .flatMap(Ipv4AddressConverter::ofLiteral)
                .filter(address -> isCanonicalForm(address, literal))
                .orElseThrow(() -> new IllegalArgumentException(
                        "Invalid IPv4 address, expected canonical dotted-quad notation such as 192.0.2.1"));
    }

    private static boolean isCanonicalForm(Inet4Address address, String literal) {
        return address.getHostAddress().equals(literal);
    }

    private static Optional<Inet4Address> ofLiteral(String literal) {
        try {
            return Optional.of(Inet4Address.ofLiteral(literal));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
