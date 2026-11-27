package io.github.pptobijas.torexitnodes.exitnode;

import java.net.Inet4Address;
import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ExitNodeController {

    private final ExitNodeCache cache;

    ExitNodeController(ExitNodeCache cache) {
        this.cache = cache;
    }

    @GetMapping("/{ip}")
    ResponseEntity<ExitNodeResponse> lookup(@PathVariable Inet4Address ip) {
        return switch (cache.lookup(ip)) {
            case ExitNodeLookup.Found(Instant lastSeenAt) ->
                    ResponseEntity.ok(new ExitNodeResponse(ip.getHostAddress(), lastSeenAt));
            case ExitNodeLookup.NotFound() -> ResponseEntity.notFound().build();
            case ExitNodeLookup.Unavailable() ->
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Tor exit list is not available");
        };
    }
}
