package io.github.pptobijas.torexitnodes.exitnode;

import java.time.Instant;

sealed interface ExitNodeLookup {

    record Found(Instant lastSeenAt) implements ExitNodeLookup {
    }

    record NotFound() implements ExitNodeLookup {
    }

    record Unavailable() implements ExitNodeLookup {
    }
}
