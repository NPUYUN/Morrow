package com.mall4j.cloud.biz.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Optional fail-closed ClamAV INSTREAM client. An absent/unavailable scanner is not CLEAN. */
@Component
public class ClamAvFileScanner {
    @Value("${biz.files.scanner.host:}") private String host;
    @Value("${biz.files.scanner.port:3310}") private int port;
    @Value("${biz.files.scanner.timeout-ms:15000}") private int timeoutMillis;

    public boolean isConfigured() { return host != null && !host.isBlank(); }

    public Result scan(InputStream input) {
        if (!isConfigured()) return Result.UNAVAILABLE;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMillis);
            socket.setSoTimeout(timeoutMillis);
            OutputStream output = socket.getOutputStream();
            output.write(new byte[]{'z', 'I', 'N', 'S', 'T', 'R', 'E', 'A', 'M', 0});
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read == 0) continue;
                output.write(new byte[]{(byte) (read >>> 24), (byte) (read >>> 16), (byte) (read >>> 8), (byte) read});
                output.write(buffer, 0, read);
            }
            output.write(new byte[]{0, 0, 0, 0});
            output.flush();
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            int value;
            while ((value = socket.getInputStream().read()) > 0 && response.size() < 1024) response.write(value);
            String message = response.toString(java.nio.charset.StandardCharsets.UTF_8);
            if (message.endsWith(" OK")) return Result.CLEAN;
            if (message.contains(" FOUND")) return Result.INFECTED;
            return Result.UNAVAILABLE;
        } catch (Exception ignored) {
            return Result.UNAVAILABLE;
        }
    }

    public enum Result { CLEAN, INFECTED, UNAVAILABLE }
}
