package com.mall4j.cloud.biz.config;

import com.sun.net.httpserver.HttpServer;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MinioClient;
import io.minio.http.Method;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Real SDK signing and loopback HTTP observation, without MinIO or cloud access. */
class MinioPresignedEndpointTest {
    private static final String KEY = "r8-local-signing-key";
    private static final String SECRET = "r8-local-signing-secret-not-a-business-credential";
    private HttpServer browser;
    private HttpServer storage;
    private final AtomicInteger browserRequests = new AtomicInteger();
    private final AtomicInteger storageRequests = new AtomicInteger();

    @BeforeEach void startEndpoints() throws Exception {
        browser = endpoint(browserRequests);
        storage = endpoint(storageRequests);
    }

    @AfterEach void stopEndpoints() {
        if (browser != null) browser.stop(0);
        if (storage != null) storage.stop(0);
    }

    @Test void explicitRegionAvoidsTheBrowserMetadataRequestMadeByTheOldClient() throws Exception {
        MinioClient oldClient = MinioClient.builder().endpoint(url(browser))
                .credentials(KEY, SECRET).build();
        URI baseline = URI.create(oldClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                .bucket("morrow-private").object("r8-baseline.png").method(Method.PUT).expiry(300)
                .extraHeaders(Map.of("Content-Type", "image/png")).build()));
        assertEquals(1, browserRequests.get(), "The no-region baseline discovers metadata through the browser address");
        browserRequests.set(0);

        MinioTemplate template = template(new OssConfig());
        URI upload = URI.create(template.getPresignedPutUrl("morrow-private", "morrow/staging/r8.png", 300, "image/png"));
        URI download = URI.create(template.getPresignedGetUrl("morrow-private", "morrow/public/r8.png", 180));

        assertEquals(0, browserRequests.get(), "Signing cannot depend on browser reachability");
        assertEquals(0, storageRequests.get(), "Signing does not require storage metadata either");
        assertPublicEndpoint(upload);
        assertPublicEndpoint(download);
        assertEquals("/morrow-private/morrow/staging/r8.png", upload.getPath());
        assertEquals("/morrow-private/morrow/public/r8.png", download.getPath());
        Map<String, String> put = query(upload);
        assertEquals("300", put.get("X-Amz-Expires"));
        // Retain the installed SDK's existing header contract, rather than adding a new one.
        assertEquals(query(baseline).get("X-Amz-SignedHeaders"), put.get("X-Amz-SignedHeaders"));
        assertTrue(put.get("X-Amz-Credential").contains("/us-east-1/s3/aws4_request"));
        assertEquals("180", query(download).get("X-Amz-Expires"));
        assertEquals("host", query(download).get("X-Amz-SignedHeaders"));
        assertNotEquals(put.get("X-Amz-Signature"), query(download).get("X-Amz-Signature"));
    }

    @Test void customRegionIsUsedWithoutDiscoveringItThroughEitherAddress() throws Exception {
        OssConfig config = new OssConfig();
        ReflectionTestUtils.setField(config, "region", "eu-west-1");
        MinioTemplate template = template(config);

        URI upload = URI.create(template.getPresignedPutUrl("morrow-private", "r8.png", 300, "image/png"));
        URI download = URI.create(template.getPresignedGetUrl("morrow-private", "r8.png", 300));

        assertTrue(query(upload).get("X-Amz-Credential").contains("/eu-west-1/s3/aws4_request"));
        assertTrue(query(download).get("X-Amz-Credential").contains("/eu-west-1/s3/aws4_request"));
        assertEquals(0, browserRequests.get());
        assertEquals(0, storageRequests.get());
    }

    @Test void signedUrlsCanBeCreatedWhileTheBrowserForwardingPortIsClosed() throws Exception {
        MinioTemplate template = template(new OssConfig());
        String address = url(browser);
        browser.stop(0);

        String upload = template.getPresignedPutUrl("morrow-private", "r8.png", 300, "image/png");
        String download = template.getPresignedGetUrl("morrow-private", "r8.png", 300);

        assertTrue(upload.startsWith(address + "/morrow-private/r8.png?"));
        assertTrue(download.startsWith(address + "/morrow-private/r8.png?"));
        assertEquals(0, storageRequests.get());
    }

    @Test void actualStorageMetadataStillUsesTheInternalEndpoint() throws Exception {
        MinioTemplate template = template(new OssConfig());

        var stat = template.statObject("morrow-private", "r8.png");

        assertEquals(1, stat.size());
        assertEquals("image/png", stat.contentType());
        assertTrue(storageRequests.get() >= 1);
        assertEquals(0, browserRequests.get());
    }

    private MinioTemplate template(OssConfig config) throws Exception {
        ReflectionTestUtils.setField(config, "endpoint", url(storage));
        ReflectionTestUtils.setField(config, "publicEndpoint", url(browser));
        config.setBucket("morrow-public");
        config.setAccessKeyId(KEY);
        config.setAccessKeySecret(SECRET);
        MinioTemplate template = new MinioTemplate();
        ReflectionTestUtils.setField(template, "ossConfig", config);
        template.afterPropertiesSet();
        return template;
    }

    private void assertPublicEndpoint(URI uri) {
        assertEquals("127.0.0.1", uri.getHost());
        assertEquals(browser.getAddress().getPort(), uri.getPort());
        assertNotEquals(storage.getAddress().getPort(), uri.getPort());
    }

    private static HttpServer endpoint(AtomicInteger requests) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            if ("HEAD".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Content-Type", "image/png");
                exchange.getResponseHeaders().set("Content-Length", "1");
                exchange.getResponseHeaders().set("ETag", "\"r8-local-object\"");
                exchange.getResponseHeaders().set("Last-Modified", "Thu, 31 Dec 2026 00:00:00 GMT");
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
                return;
            }
            byte[] xml = "<LocationConstraint xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\">us-east-1</LocationConstraint>"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/xml");
            exchange.sendResponseHeaders(200, xml.length);
            try (var body = exchange.getResponseBody()) { body.write(xml); }
        });
        server.start();
        return server;
    }

    private static String url(HttpServer server) { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    private static Map<String, String> query(URI uri) {
        Map<String, String> result = new HashMap<>();
        for (String field : uri.getRawQuery().split("&")) {
            String[] pair = field.split("=", 2);
            result.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8), URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
        }
        return result;
    }
}
