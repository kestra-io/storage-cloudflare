package io.kestra.storage.cloudflare;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-process forward proxy answering 407 until it receives the expected Basic credentials,
 * then relaying the connection to a fixed target. Plain forwarding and CONNECT tunnels are both supported:
 * the SDK Apache client forwards plain HTTP requests, the CRT client always opens a CONNECT tunnel.
 */
final class AuthProxy implements Closeable {
    private final ServerSocket server;
    private final String expectedAuthorization;
    private final String targetHost;
    private final int targetPort;
    private final AtomicInteger challenges = new AtomicInteger();
    private final List<String> authenticatedUserAgents = new CopyOnWriteArrayList<>();
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();

    AuthProxy(String username, String password, String targetHost, int targetPort) throws IOException {
        this.expectedAuthorization = "Basic " + Base64.getEncoder()
            .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
        this.targetHost = targetHost;
        this.targetPort = targetPort;
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        var acceptor = new Thread(this::acceptLoop, "auth-proxy-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    int port() {
        return server.getLocalPort();
    }

    int challenges() {
        return challenges.get();
    }

    List<String> authenticatedUserAgents() {
        return authenticatedUserAgents;
    }

    int authenticatedRequests() {
        return authenticatedUserAgents.size();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                var client = server.accept();
                sockets.add(client);
                var handler = new Thread(() -> handle(client), "auth-proxy-conn");
                handler.setDaemon(true);
                handler.start();
            } catch (IOException e) {
                return;
            }
        }
    }

    private void handle(Socket client) {
        try {
            var in = client.getInputStream();
            var out = client.getOutputStream();
            var head = readHead(in);
            if (head == null) {
                client.close();
                return;
            }
            var authorization = header(head, "Proxy-Authorization");
            if (!expectedAuthorization.equals(authorization)) {
                challenges.incrementAndGet();
                out.write(("HTTP/1.1 407 Proxy Authentication Required\r\n"
                    + "Proxy-Authenticate: Basic realm=\"test\"\r\n"
                    + "Content-Length: 0\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                client.close();
                return;
            }
            var tunnel = head.startsWith("CONNECT ");
            // A tunnelled request is opaque, so a CONNECT is recorded as such instead of by User-Agent.
            authenticatedUserAgents.add(tunnel ? "CONNECT" : String.valueOf(header(head, "User-Agent")));

            try (var target = new Socket(targetHost, targetPort)) {
                sockets.add(target);
                var targetOut = target.getOutputStream();
                if (tunnel) {
                    out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } else {
                    targetOut.write(head.getBytes(StandardCharsets.ISO_8859_1));
                    targetOut.flush();
                }
                var upstream = new Thread(() -> pipe(in, targetOut), "auth-proxy-up");
                upstream.setDaemon(true);
                upstream.start();
                pipe(target.getInputStream(), out);
            }
            client.close();
        } catch (IOException ignored) {
            // connection torn down by either side
        }
    }

    private static void pipe(InputStream from, OutputStream to) {
        var buffer = new byte[8192];
        try {
            int read;
            while ((read = from.read(buffer)) != -1) {
                to.write(buffer, 0, read);
                to.flush();
            }
        } catch (IOException ignored) {
            // peer closed
        }
    }

    // Reads byte by byte so no body bytes are consumed before relaying.
    private static String readHead(InputStream in) throws IOException {
        var buffer = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            buffer.write(b);
            var size = buffer.size();
            if (size >= 4 && b == '\n') {
                var bytes = buffer.toByteArray();
                if (bytes[size - 2] == '\r' && bytes[size - 3] == '\n' && bytes[size - 4] == '\r') {
                    return buffer.toString(StandardCharsets.ISO_8859_1);
                }
            }
        }
        return null;
    }

    private static String header(String head, String name) {
        for (var line : head.split("\r\n")) {
            var idx = line.indexOf(':');
            if (idx > 0 && line.substring(0, idx).equalsIgnoreCase(name)) {
                return line.substring(idx + 1).trim();
            }
        }
        return null;
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (var socket : sockets) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
    }
}
