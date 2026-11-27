package io.github.pptobijas.torexitnodes.exitnode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.springframework.http.HttpStatus;

final class StubExitListServer implements AutoCloseable {

    private static final String PATH = "/exit-addresses";
    private static final Inet4Address LOOPBACK = Inet4Address.ofLiteral("127.0.0.1");
    private static final int ANY_FREE_PORT = 0;
    private static final int DEFAULT_BACKLOG = 0;
    private static final int STOP_WITHOUT_DELAY = 0;
    private static final long NO_RESPONSE_BODY = -1;

    private final HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private volatile HttpHandler handler = exchange -> respond(exchange, HttpStatus.SERVICE_UNAVAILABLE, "");

    StubExitListServer() {
        try {
            server = HttpServer.create(new InetSocketAddress(LOOPBACK, ANY_FREE_PORT), DEFAULT_BACKLOG);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext(PATH, exchange -> {
            requests.incrementAndGet();
            handler.handle(exchange);
        });
        server.start();
    }

    URI url() {
        return URI.create("http://%s:%d%s"
                .formatted(LOOPBACK.getHostAddress(), server.getAddress().getPort(), PATH));
    }

    int requestCount() {
        return requests.get();
    }

    void respondWith(HttpStatus status, String body) {
        respondWith(exchange -> respond(exchange, status, body));
    }

    void respondWith(HttpHandler handler) {
        this.handler = handler;
    }

    @Override
    public void close() {
        server.stop(STOP_WITHOUT_DELAY);
    }

    private static void respond(HttpExchange exchange, HttpStatus status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try (exchange) {
            exchange.sendResponseHeaders(status.value(), bytes.length == 0 ? NO_RESPONSE_BODY : bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
