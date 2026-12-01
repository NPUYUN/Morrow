package com.mall4j.cloud.biz.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClamAvFileScannerTest {

    @Test
    void streamsTheFileUsingInstreamAndMapsCleanAndInfectedReplies() throws Exception {
        byte[] payload = "synthetic clean fixture".getBytes(StandardCharsets.UTF_8);
        assertEquals(ClamAvFileScanner.Result.CLEAN, scanWithReply(payload, "stream: OK"));
        assertEquals(ClamAvFileScanner.Result.INFECTED,
                scanWithReply(payload, "stream: Win.Test.EICAR_HDB-1 FOUND"));
    }

    @Test
    void completeScanHasAnOverallDeadlineAndFailsClosedWhenScannerStalls() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                var peer = executor.submit(() -> {
                    try (Socket versionSocket = server.accept()) {
                        respondWithDatabaseVersion(versionSocket);
                    }
                    try (Socket socket = server.accept()) {
                        readInstreamPayload(socket.getInputStream());
                        Thread.sleep(500);
                    }
                    return null;
                });

                ClamAvFileScanner scanner = scanner(server.getLocalPort(), 80);
                long startedAt = System.nanoTime();
                ClamAvFileScanner.Result result = scanner.scan(InputStream.nullInputStream());
                long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

                assertEquals(ClamAvFileScanner.Result.UNAVAILABLE, result);
                assertTrue(elapsedMillis < 1_000, "overall timeout must bound a stalled scan");
                peer.get(2, TimeUnit.SECONDS);
            } finally {
                executor.shutdownNow();
            }
        }
    }

    @Test
    void refusesToScanWhenDaemonHasNoLoadedSignatureDatabase() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                var peer = executor.submit(() -> {
                    try (Socket socket = server.accept()) {
                        assertCommand(socket.getInputStream(), "zVERSION\0");
                        DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                        output.write("ClamAV 1.4.7/0/Mon Dec 1 00:00:00 2026".getBytes(StandardCharsets.UTF_8));
                        output.writeByte(0);
                        output.flush();
                        socket.setSoTimeout(1_000);
                        assertEquals(-1, socket.getInputStream().read(), "must close without sending INSTREAM");
                    }
                    return null;
                });

                assertEquals(ClamAvFileScanner.Result.UNAVAILABLE,
                        scanner(server.getLocalPort(), 2_000).scan(InputStream.nullInputStream()));
                peer.get(2, TimeUnit.SECONDS);
            } finally {
                executor.shutdownNow();
            }
        }
    }

    @Test
    void missingHostFailsClosedWithoutOpeningAConnection() {
        ClamAvFileScanner scanner = new ClamAvFileScanner();
        assertEquals(ClamAvFileScanner.Result.UNAVAILABLE, scanner.scan(InputStream.nullInputStream()));
    }

    @Test
    void malformedAndDaemonErrorRepliesNeverPublishACleanResult() throws Exception {
        byte[] payload = "synthetic protocol fixture".getBytes(StandardCharsets.UTF_8);
        for (String reply : new String[]{"some unrelated OK", "stream: Signature FOUND OK",
                "stream: ERROR\nstream: OK", "INSTREAM size limit exceeded. ERROR", "stream: UNKNOWN"}) {
            assertEquals(ClamAvFileScanner.Result.UNAVAILABLE, scanWithReply(payload, reply), reply);
        }
    }

    private static ClamAvFileScanner.Result scanWithReply(byte[] payload, String reply) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                var peer = executor.submit(() -> {
                    try (Socket versionSocket = server.accept()) {
                        respondWithDatabaseVersion(versionSocket);
                    }
                    try (Socket socket = server.accept()) {
                        byte[] received = readInstreamPayload(socket.getInputStream());
                        assertTrue(java.util.Arrays.equals(payload, received));
                        DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                        output.write(reply.getBytes(StandardCharsets.UTF_8));
                        output.writeByte(0);
                        output.flush();
                    }
                    return null;
                });
                ClamAvFileScanner.Result result = scanner(server.getLocalPort(), 2_000)
                        .scan(new java.io.ByteArrayInputStream(payload));
                peer.get(2, TimeUnit.SECONDS);
                return result;
            } finally {
                executor.shutdownNow();
            }
        }
    }

    private static byte[] readInstreamPayload(InputStream input) throws Exception {
        DataInputStream data = new DataInputStream(input);
        assertCommand(data, "zINSTREAM\0");
        java.io.ByteArrayOutputStream payload = new java.io.ByteArrayOutputStream();
        while (true) {
            int size = data.readInt();
            if (size == 0) return payload.toByteArray();
            payload.write(data.readNBytes(size));
        }
    }

    private static void respondWithDatabaseVersion(Socket socket) throws Exception {
        assertCommand(socket.getInputStream(), "zVERSION\0");
        DataOutputStream output = new DataOutputStream(socket.getOutputStream());
        output.write("ClamAV 1.4.7/27836/Mon Dec 1 00:00:00 2026".getBytes(StandardCharsets.UTF_8));
        output.writeByte(0);
        output.flush();
    }

    private static void assertCommand(InputStream input, String expected) throws Exception {
        byte[] command = input.readNBytes(expected.length());
        assertEquals(expected, new String(command, StandardCharsets.US_ASCII));
    }

    private static ClamAvFileScanner scanner(int port, int timeoutMillis) {
        ClamAvFileScanner scanner = new ClamAvFileScanner();
        ReflectionTestUtils.setField(scanner, "host", "127.0.0.1");
        ReflectionTestUtils.setField(scanner, "port", port);
        ReflectionTestUtils.setField(scanner, "timeoutMillis", timeoutMillis);
        return scanner;
    }
}
