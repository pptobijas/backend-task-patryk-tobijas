# Tor Exit Nodes

HTTP service that tells whether an IPv4 address is a Tor exit node. Lookups use an in-memory copy of the official
list (https://check.torproject.org/exit-addresses), refreshed in the background; requests never call the upstream.

## Behaviour and assumptions

- The list is fetched at startup, then `refresh-interval` (15m) after each attempt finishes, so refreshes never overlap.
  Each successful fetch replaces the whole snapshot atomically, so delisted addresses stop matching.
- A failed or invalid fetch keeps the previous snapshot, which stays usable for `max-snapshot-age` (2h) after its fetch.
  Past that, or before the first success, lookups return 503; a failed first fetch is retried a full interval later.
- Only `ExitAddress` lines are parsed: UTC timestamps, the latest one per IP, IPv6 exits ignored. Isolated malformed
  records are skipped; a payload with no valid records or over 10% malformed ones is rejected and the old snapshot kept.
- Input must be canonical dotted-quad IPv4 (`Inet4Address.ofLiteral` plus a round-trip check, no DNS). Leading zeros,
  short forms like `1.2.3`, IPv6 including `::ffff:a.b.c.d`, hostnames and whitespace get 400.
- Non-public addresses get a definitive 404 even with no data loaded: `0.0.0.0`, loopback (127/8), private (10/8,
  172.16/12, 192.168/16), link-local (169.254/16) and multicast (224/4). Other special ranges (broadcast, 100.64/10,
  documentation ranges, 240/4) are looked up normally.

## API

`GET /{ipv4}` and `HEAD /{ipv4}`. Spring MVC serves HEAD from the GET mapping: same status, no body.

- `200` listed exit node, JSON body on GET
- `404` not listed or non-public, empty body
- `400` not a canonical dotted-quad IPv4 address
- `503` no usable snapshot
- `405` any other method

Except on HEAD, 400, 405 and 503 return Spring Boot's default error JSON. `lastSeenAt` is the latest upstream
`ExitAddress` observation for the IP (UTC), not the time of our refresh.

```bash
IP=$(curl -s https://check.torproject.org/exit-addresses | grep -m1 ExitAddress | cut -d' ' -f2)  # a listed exit
curl -i "http://localhost:8080/$IP"        # 200 with JSON
curl -I "http://localhost:8080/$IP"        # 200, no body
curl -I http://localhost:8080/192.0.2.99   # 404
```

Example body. The address is a documentation-range test fixture, not a real exit:

```json
{"ip":"203.0.113.30","lastSeenAt":"2026-11-26T17:30:00Z"}
```

## Health and logging

- `/actuator/health/liveness` and `/actuator/health/readiness` don't depend on Tor; readiness deliberately ignores data
  availability so instances keep answering (503 if needed) during an outage. The Docker `HEALTHCHECK` uses liveness.
- `/actuator/health` includes an `exitNode` component: UP with `fetchedAt` and `addresses`, DOWN with a `reason` before
  the first load or after expiry, which turns the aggregate into 503. Health is the only exposed Actuator endpoint.
- The first refresh failure logs a WARN with the source URL and cause chain, each repeat logs one line, and recovery
  logs INFO. Rejected client requests are not logged.

## Tech stack

Java 25 and Spring Boot 4.2: Spring MVC on Tomcat 11, `RestClient` over the JDK HTTP client, Actuator and Jackson 3.
Builds with the Maven Wrapper. Tests use JUnit Jupiter 6, AssertJ, Mockito 5, Spring Boot Test (`MockMvcTester`) and
Awaitility, with the JDK `HttpServer` as a stub upstream.

## Build, test and run (JDK 25)

```bash
./mvnw verify                               # unit/slice tests (*Test) and integration tests (*IT)
./mvnw package                              # unit tests, then target/tor-exit-nodes-1.0.0.jar
java -jar target/tor-exit-nodes-1.0.0.jar   # or ./mvnw spring-boot:run; listens on 8080
docker build -t tor-exit-nodes .
docker run --rm -p 8080:8080 tor-exit-nodes
```

Integration tests run the full application against a local stub upstream, never the real Tor endpoint. The image is a
multi-stage build with a JRE runtime and a non-root user (uid 10001); `src/test` is excluded from its build context.

## Configuration

Defaults are under `tor.exit-nodes` in `application.yaml`. Override them with environment variables such as
`TOR_EXIT_NODES_REFRESH_INTERVAL=10m` (`docker run -e ...`). Invalid values fail startup with a clear message.

- `source-url`: `https://check.torproject.org/exit-addresses`
- `refresh-interval`: `15m`
- `max-snapshot-age`: `2h`, must exceed `refresh-interval + connect-timeout + read-timeout`
- `connect-timeout`: `3s`, `read-timeout`: `10s` (the read timeout covers the whole response)
- `max-response-size`: `5MB`

## Improvements with more time

- Retry with backoff while no snapshot exists, instead of waiting a full interval after a failed first fetch.
- Conditional requests (`If-None-Match`; the upstream sends an `ETag` and answers 304) to skip unchanged downloads.
- Micrometer metrics for refresh outcomes and snapshot age. Micrometer already comes with Actuator.
- Reject a refresh whose list is sharply smaller than the previous snapshot.
- `Retry-After` on 503 responses.
- A CI pipeline running `./mvnw verify` and the Docker build.
