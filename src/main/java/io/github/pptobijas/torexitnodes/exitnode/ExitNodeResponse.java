package io.github.pptobijas.torexitnodes.exitnode;

import java.time.Instant;

record ExitNodeResponse(String ip, Instant lastSeenAt) {
}
