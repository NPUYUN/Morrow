package com.mall4j.cloud.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.config.HttpClientFactory;
import org.springframework.cloud.gateway.config.HttpClientProperties;
import org.springframework.cloud.gateway.config.HttpClientSslConfigurer;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GatewayConnectionPoolTest {
    private HttpClientProperties configuredProperties() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isRegularFile(root.resolve("infra/local/nacos/mall4cloud-gateway.yml"))) {
            root = root.getParent();
        }
        assertNotNull(root, "repository gateway Nacos configuration must be present");
        var environment = new StandardEnvironment();
        var sources = new YamlPropertySourceLoader().load("gateway",
                new FileSystemResource(root.resolve("infra/local/nacos/mall4cloud-gateway.yml")));
        sources.forEach(source -> environment.getPropertySources().addFirst(source));
        return Binder.get(environment).bind("spring.cloud.gateway.httpclient", HttpClientProperties.class).get();
    }

    private HttpClient client(HttpClientProperties properties) throws Exception {
        var server = new ServerProperties();
        var ssl = new HttpClientSslConfigurer(properties.getSsl(), server, null);
        var factory = new HttpClientFactory(properties, server, ssl, List.of());
        factory.afterPropertiesSet();
        return factory.getObject();
    }

    private Mono<String> post(HttpClient client, int port) {
        return client.post().uri("http://127.0.0.1:" + port + "/login")
                .send(reactor.netty.ByteBufFlux.fromString(Mono.just("synthetic")))
                .responseSingle((response, body) -> {
                    if (response.status().code() != 200) return Mono.error(new IllegalStateException("unexpected status"));
                    return body.asString();
                }).timeout(Duration.ofSeconds(10));
    }

    @Test
    void configuredPoolReusesWarmConnectionsAndRetiresIdleConnectionsBeforeDownstream() throws Exception {
        var configured = configuredProperties();
        assertEquals(Duration.ofSeconds(30), configured.getPool().getMaxIdleTime());
        assertEquals(Duration.ofSeconds(10), configured.getPool().getEvictionInterval());
        // Scale both configured intervals by 100 for a local socket test.
        configured.getPool().setMaxIdleTime(configured.getPool().getMaxIdleTime().dividedBy(100));
        configured.getPool().setEvictionInterval(configured.getPool().getEvictionInterval().dividedBy(100));
        var baseline = client(new HttpClientProperties());
        var tuned = client(configured);
        var requests = new AtomicInteger();
        var downstream = HttpServer.create().host("127.0.0.1").port(0).idleTimeout(Duration.ofSeconds(3))
                .handle((request, response) -> {
                    var id = new AtomicReference<String>();
                    request.withConnection(connection -> id.set(connection.channel().id().asLongText()));
                    return request.receive().then(Mono.defer(() -> {
                        requests.incrementAndGet();
                        return response.sendString(Mono.just(id.get())).then();
                    }));
                }).bindNow();
        try {
            String baselineFirst = post(baseline, downstream.port()).block();
            String tunedFirst = post(tuned, downstream.port()).block();
            assertEquals(tunedFirst, post(tuned, downstream.port()).block(), "warm connection should be reused");
            Thread.sleep(800);
            String baselineAfterIdle = post(baseline, downstream.port()).block();
            String tunedAfterIdle = post(tuned, downstream.port()).block();
            assertEquals(baselineFirst, baselineAfterIdle, "baseline retains idle socket");
            assertNotEquals(tunedFirst, tunedAfterIdle, "configured factory must retire idle socket");
            var baselineFirstWave = wave(baseline, downstream.port());
            var first = wave(tuned, downstream.port());
            Thread.sleep(3200); // downstream has also closed its idle sockets
            var baselineSecondWave = wave(baseline, downstream.port());
            var second = wave(tuned, downstream.port());
            assertEquals(50, baselineFirstWave.size());
            assertEquals(50, baselineSecondWave.size());
            assertEquals(50, first.size());
            assertEquals(50, second.size());
            assertEquals(205, requests.get(), "each POST must reach the local handler once");
            System.out.printf("Pool comparison: baseline idle reused=%s, configured idle reused=%s, "
                            + "baseline waves=%d/%d, configured waves=%d/%d, handler requests=%d%n",
                    baselineFirst.equals(baselineAfterIdle), tunedFirst.equals(tunedAfterIdle),
                    baselineFirstWave.size(), baselineSecondWave.size(), first.size(), second.size(), requests.get());
        } finally {
            downstream.disposeNow();
        }
    }

    private List<String> wave(HttpClient client, int port) {
        return Flux.range(0, 50).flatMap(i -> post(client, port), 50).collectList().block();
    }

    @Test
    void downstreamClosingBeforeResponseRemainsAnObservableFailure() throws Exception {
        var client = client(configuredProperties());
        var attempts = new AtomicInteger();
        var downstream = HttpServer.create().host("127.0.0.1").port(0)
                .handle((request, response) -> request.receive().then(Mono.defer(() -> {
                    attempts.incrementAndGet();
                    response.withConnection(connection -> connection.dispose());
                    return Mono.empty();
                }))).bindNow();
        try {
            assertThrows(RuntimeException.class, () -> post(client, downstream.port()).block());
            assertEquals(1, attempts.get(), "a failed POST must not be replayed");
        } finally {
            downstream.disposeNow();
        }
    }
}
