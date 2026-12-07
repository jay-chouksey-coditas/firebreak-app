package com.firebreak.app.stream;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** A tiny browser stand-in: opens the stream, collects lines on a background thread, lets tests wait for them. */
final class SseTestClient implements AutoCloseable {

    static final String END = "<<end of stream>>";

    private final LinkedBlockingQueue<String> lines = new LinkedBlockingQueue<>();
    private final Thread reader;
    final int status;
    final String contentType;
    private final Stream<String> body;

    private SseTestClient(HttpResponse<Stream<String>> response) {
        this.status = response.statusCode();
        this.contentType = response.headers().firstValue("Content-Type").orElse("");
        this.body = response.body();
        this.reader = Thread.ofVirtual().start(() -> {
            try {
                body.forEach(lines::add);
            } catch (RuntimeException e) {
                // connection closed by the test
            } finally {
                lines.add(END);
            }
        });
    }

    static SseTestClient open(int port, String path, String bearer) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Accept", "text/event-stream");
        if (bearer != null) {
            b.header("Authorization", "Bearer " + bearer);
        }
        return new SseTestClient(HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofLines()));
    }

    /** The next line, or null after the timeout. */
    String nextLine(long millis) throws InterruptedException {
        return lines.poll(millis, TimeUnit.MILLISECONDS);
    }

    /** The next {@code data:} payload, skipping ids, comments and blank lines; null on timeout, END at end of stream. */
    String nextData(long millis) throws InterruptedException {
        long deadline = System.nanoTime() + millis * 1_000_000;
        while (true) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left <= 0) {
                return null;
            }
            String line = lines.poll(left, TimeUnit.MILLISECONDS);
            if (line == null) {
                return null;
            }
            if (line.equals(END)) {
                lines.add(END);
                return END;
            }
            if (line.startsWith("data:")) {
                return line.substring(5).strip();
            }
        }
    }

    /** Waits for a line starting with the prefix; returns it, or null on timeout. */
    String awaitLine(String prefix, long millis) throws InterruptedException {
        long deadline = System.nanoTime() + millis * 1_000_000;
        while (true) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left <= 0) {
                return null;
            }
            String line = lines.poll(left, TimeUnit.MILLISECONDS);
            if (line == null) {
                return null;
            }
            if (line.startsWith(prefix) || line.equals(END)) {
                return line;
            }
        }
    }

    @Override
    public void close() {
        try {
            body.close();
        } catch (RuntimeException e) {
            // already closed
        }
        reader.interrupt();
    }
}
