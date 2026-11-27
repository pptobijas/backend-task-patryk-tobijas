package io.github.pptobijas.torexitnodes.exitnode;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.http.HttpStatus;

record RawHeadResponse(HttpStatus status, String afterHeaders) {

    private static final String LINE_END = "\r\n";
    private static final String HEADERS_END = LINE_END + LINE_END;
    private static final String REQUEST_TEMPLATE =
            "HEAD %s HTTP/1.1" + LINE_END + "Host: localhost" + LINE_END + "Connection: close" + HEADERS_END;
    private static final String STATUS_LINE_SEPARATOR = " ";
    private static final int STATUS_CODE_POSITION = 1;
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    static RawHeadResponse send(int port, String path) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(Math.toIntExact(READ_TIMEOUT.toMillis()));
            socket.getOutputStream().write(REQUEST_TEMPLATE.formatted(path).getBytes(StandardCharsets.US_ASCII));
            String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
            int headersEnd = response.indexOf(HEADERS_END);
            if (headersEnd < 0) {
                throw new IOException("Incomplete HTTP response: " + response);
            }
            String statusLine = response.substring(0, response.indexOf(LINE_END));
            String statusCode = statusLine.split(STATUS_LINE_SEPARATOR)[STATUS_CODE_POSITION];
            return new RawHeadResponse(HttpStatus.valueOf(Integer.parseInt(statusCode)),
                    response.substring(headersEnd + HEADERS_END.length()));
        }
    }
}
