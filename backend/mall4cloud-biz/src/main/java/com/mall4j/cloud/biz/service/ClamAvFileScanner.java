package com.mall4j.cloud.biz.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.AsynchronousSocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Optional fail-closed ClamAV INSTREAM client. An absent/unavailable scanner is not CLEAN. */
@Component
public class ClamAvFileScanner {

    private static final Pattern LOADED_DATABASE_VERSION = Pattern.compile("^ClamAV [^/]+/[1-9][0-9]*/.*$");
    private static final Pattern INFECTED_STREAM = Pattern.compile("^stream: [^\\r\\n]+ FOUND$");
    @Value("${biz.files.scanner.host:}") private String host;
    @Value("${biz.files.scanner.port:3310}") private int port;
    @Value("${biz.files.scanner.timeout-ms:15000}") private int timeoutMillis;

    public boolean isConfigured() { return host != null && !host.isBlank(); }

    public Result scan(InputStream input) {
        if (!isConfigured()) return Result.UNAVAILABLE;
        long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(timeoutMillis, 1));
        long deadline = System.nanoTime() + timeoutNanos;
        try {
            String version;
            try (AsynchronousSocketChannel versionSocket = AsynchronousSocketChannel.open()) {
                await(versionSocket.connect(new InetSocketAddress(host, port)), deadline);
                writeFully(versionSocket, ByteBuffer.wrap(new byte[]{'z', 'V', 'E', 'R', 'S', 'I', 'O', 'N', 0}), deadline);
                version = readReply(versionSocket, deadline, 256);
            }
            if (version == null || !LOADED_DATABASE_VERSION.matcher(version).matches()) return Result.UNAVAILABLE;

            try (AsynchronousSocketChannel socket = AsynchronousSocketChannel.open()) {
                await(socket.connect(new InetSocketAddress(host, port)), deadline);
                writeFully(socket, ByteBuffer.wrap(new byte[]{'z', 'I', 'N', 'S', 'T', 'R', 'E', 'A', 'M', 0}), deadline);
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (System.nanoTime() >= deadline) throw new TimeoutException("ClamAV scan timed out");
                    if (read == 0) continue;
                    writeFully(socket, ByteBuffer.wrap(new byte[]{(byte) (read >>> 24), (byte) (read >>> 16), (byte) (read >>> 8), (byte) read}), deadline);
                    writeFully(socket, ByteBuffer.wrap(buffer, 0, read), deadline);
                }
                writeFully(socket, ByteBuffer.wrap(new byte[]{0, 0, 0, 0}), deadline);
                String message = readReply(socket, deadline, 1024);
                if (message == null) return Result.UNAVAILABLE;
                if ("stream: OK".equals(message)) return Result.CLEAN;
                if (INFECTED_STREAM.matcher(message).matches()) return Result.INFECTED;
                return Result.UNAVAILABLE;
            }
        } catch (Exception ignored) {
            return Result.UNAVAILABLE;
        }
    }

    private static String readReply(AsynchronousSocketChannel socket, long deadline, int maxBytes) throws Exception {
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        ByteBuffer responseBuffer = ByteBuffer.allocate(Math.min(maxBytes, 256));
        while (response.size() < maxBytes) {
            responseBuffer.clear();
            int received = await(socket.read(responseBuffer), deadline);
            if (received < 0) return null;
            responseBuffer.flip();
            while (responseBuffer.hasRemaining()) {
                byte value = responseBuffer.get();
                if (value == 0) return response.toString(StandardCharsets.UTF_8);
                response.write(value);
                if (response.size() >= maxBytes) return null;
            }
        }
        return null;
    }

    private static void writeFully(AsynchronousSocketChannel socket, ByteBuffer buffer, long deadline) throws Exception {
        while (buffer.hasRemaining()) {
            int written = await(socket.write(buffer), deadline);
            if (written < 0) throw new IllegalStateException("ClamAV closed the scan connection while receiving data");
        }
    }

    private static <T> T await(Future<T> operation, long deadline) throws Exception {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            operation.cancel(true);
            throw new TimeoutException("ClamAV scan timed out");
        }
        try {
            return operation.get(remaining, TimeUnit.NANOSECONDS);
        } catch (Exception failure) {
            operation.cancel(true);
            throw failure;
        }
    }

    public enum Result { CLEAN, INFECTED, UNAVAILABLE }
}
