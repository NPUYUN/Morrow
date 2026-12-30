package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.multishop.feign.ActivityTransactionFeignClient;
import com.mall4j.cloud.api.product.vo.CommercialPrice;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.interceptor.TransactionAttribute;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Explicit opt-in integration probe for the first commercial-price write.
 *
 * The test only accepts a MySQL schema hosted by this repo's isolated runtime
 * directory. It never falls back to H2 or a shared/local application database.
 * Use MORROW_SETTLEMENT_TEST_EXPECTATION=comparison, MORROW_SETTLEMENT_TEST_JDBC_URL,
 * MORROW_SETTLEMENT_TEST_DB_USER, MORROW_SETTLEMENT_TEST_DB_PASSWORD,
 * MORROW_SETTLEMENT_TEST_BASELINE_SOURCE and MORROW_SETTLEMENT_RUNTIME_ROOT.
 */
@EnabledIfEnvironmentVariable(named = "MORROW_SETTLEMENT_TEST_JDBC_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/morrow_settlement_lab_[a-z0-9]+")
class CommercialSettlementMySqlConcurrencyTest {
    private static final String SERVICE_CLASS = "com.mall4j.cloud.order.service.CommercialSettlementService";
    private static final Pattern JDBC_URL = Pattern.compile(
            "^jdbc:mysql://127\\.0\\.0\\.1:([0-9]{4,5})/(morrow_settlement_lab_[a-z0-9]+)$");

    @Test
    void firstPriceWritesAreMeasuredAgainstTheReportedBaselineAndCandidate() throws Exception {
        String url = requiredEnv("MORROW_SETTLEMENT_TEST_JDBC_URL");
        String user = requiredEnv("MORROW_SETTLEMENT_TEST_DB_USER");
        String password = requiredEnv("MORROW_SETTLEMENT_TEST_DB_PASSWORD");
        String expectation = requiredEnv("MORROW_SETTLEMENT_TEST_EXPECTATION");
        assertEquals("comparison", expectation, "this integration probe runs both baseline and candidate in one Maven invocation");
        Matcher matcher = JDBC_URL.matcher(url);
        assertTrue(matcher.matches(), "test URL must be a dedicated 127.0.0.1 morrow_settlement_lab_* schema");
        int port = Integer.parseInt(matcher.group(1));
        assertTrue(port > 1024 && port != 3306 && port != 13306 && port != 13316,
                "test port must not be a conventional/shared MySQL port");

        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, user, password);
        JdbcTemplate jdbc = new BarrierJdbcTemplate(dataSource);
        verifyIsolatedMySql(jdbc, matcher.group(2), port);
        createIsolatedSchema(jdbc);

        List<WaveResult> baseline = runMode("baseline", jdbc, dataSource, 1);
        List<WaveResult> candidate = runMode("candidate", jdbc, dataSource, 11);
        assertTrue(baseline.stream().mapToInt(WaveResult::failures).sum() > 0,
                "reported baseline implementation should reproduce a first-price write failure");
        assertTrue(baseline.stream().mapToInt(WaveResult::deadlocks).sum() > 0
                        || baseline.stream().mapToInt(WaveResult::lockTimeouts).sum() > 0,
                "baseline failures must be attributable to MySQL deadlocks or lock timeouts");
        assertEquals(0, candidate.stream().mapToInt(WaveResult::failures).sum(),
                "candidate must commit every distinct first price write");
        assertEquals(0, candidate.stream().mapToInt(WaveResult::deadlocks).sum(),
                "candidate must not add InnoDB deadlocks");
        assertEquals(0, candidate.stream().mapToInt(WaveResult::lockTimeouts).sum(),
                "candidate must not time out waiting for a first price write");
    }

    private List<WaveResult> runMode(String mode, JdbcTemplate jdbc, DriverManagerDataSource dataSource, int waveOffset)
            throws Exception {
        ActivityTransactionFeignClient activity = mock(ActivityTransactionFeignClient.class);
        when(activity.reserve(any())).thenAnswer(call -> ServerResponseEntity.success(Map.of("status", "RESERVED")));
        List<WaveResult> waves = new ArrayList<>();
        try (ServiceInvoker service = newServiceInvoker(jdbc, dataSource, activity, mode)) {
            waves.add(runWave(service, jdbc, mode, waveOffset, 20));
            waves.add(runWave(service, jdbc, mode, waveOffset + 1, 20));
            waves.add(runWave(service, jdbc, mode, waveOffset + 2, 50));

            CaseData sample = waves.stream().flatMap(result -> result.successCases().stream()).findFirst()
                    .orElseThrow(() -> new AssertionError("at least one transaction must commit for replay checks"));
            service.reserve(sample.userId(), sample.groupId(), null, sample.snapshot(), List.of(sample.orderId()));
            assertPrice(jdbc, sample, sample.snapshot().quoteId(), 101, 1);

            if (mode.equals("candidate")) {
                checkConcurrentReplay(jdbc, service, sample);
                checkReplacement(jdbc, service, activity, sample);
            }

            CaseData rollback = caseData(waveOffset + 3, 1);
            insertOrderItem(jdbc, rollback);
            rejectReservation(activity, service, rollback, null, rollback.snapshot());
            assertEquals(0, count(jdbc, "SELECT COUNT(*) FROM order_item_commercial_price WHERE order_item_id=?", rollback.itemId()),
                    "activity failure must roll back the price row");
            assertEquals(0, count(jdbc, "SELECT COUNT(*) FROM order_item_commercial_price_history WHERE order_item_id=?", rollback.itemId()),
                    "activity failure must roll back the history row");
        }

        for (WaveResult wave : waves) {
            System.out.printf("SETTLEMENT_MYSQL mode=%s wave=%d attempted=%d firstSuccess=%d deadlock1213=%d lockTimeout1205=%d otherFailures=%d deadlockDelta=%d priceRows=%d ownerMismatches=%d duplicatePriceRows=%d historyRows=%d%n",
                    mode, wave.number(), wave.attempted(), wave.successes(), wave.deadlocks(), wave.lockTimeouts(),
                    wave.otherFailures(), wave.deadlockDelta(), wave.priceRows(), wave.ownerMismatches(), wave.duplicateRows(), wave.historyRows());
        }
        System.out.printf("SETTLEMENT_MYSQL mode=%s replay=one-row rollback=price-and-history-absent%n", mode);
        return waves;
    }

    private void assertPrice(JdbcTemplate jdbc, CaseData sample, String quote, long fee, int historySize) {
        assertEquals(1, count(jdbc, "SELECT COUNT(*) FROM order_item_commercial_price WHERE order_item_id=? "
                + "AND order_id=? AND user_id=? AND quote_id=? AND price_json->>'$.skuId'=? "
                + "AND price_json->>'$.effectivePriceFee'=?", sample.itemId(), sample.orderId(), sample.userId(),
                quote, Long.toString(sample.skuId()), Long.toString(fee)));
        assertEquals(historySize, count(jdbc, "SELECT COUNT(*) FROM order_item_commercial_price_history "
                + "WHERE order_item_id=?", sample.itemId()));
        assertEquals(1, count(jdbc, "SELECT COUNT(*) FROM order_item_commercial_price_history "
                + "WHERE order_item_id=? AND quote_id=? AND price_json->>'$.effectivePriceFee'=?",
                sample.itemId(), quote, Long.toString(fee)));
    }

    private void checkConcurrentReplay(JdbcTemplate jdbc, ServiceInvoker service, CaseData sample) throws Exception {
        int workers = 10;
        int before = deadlockCount(jdbc);
        CyclicBarrier start = new CyclicBarrier(workers);
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        List<Future<Void>> replies = new ArrayList<>();
        try {
            for (int i = 0; i < workers; i++) {
                replies.add(pool.submit(() -> {
                    start.await(15, TimeUnit.SECONDS);
                    service.reserve(sample.userId(), sample.groupId(), null, sample.snapshot(), List.of(sample.orderId()));
                    return null;
                }));
            }
            for (Future<Void> reply : replies) reply.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS));
        }
        assertEquals(before, deadlockCount(jdbc));
        assertPrice(jdbc, sample, sample.snapshot().quoteId(), 101, 1);
        System.out.println("SETTLEMENT_MYSQL mode=candidate concurrentReplay=10 priceRows=1 historyRows=1 deadlockDelta=0");
    }

    private void checkReplacement(JdbcTemplate jdbc, ServiceInvoker service, ActivityTransactionFeignClient activity,
                                  CaseData sample) {
        String original = sample.snapshot().quoteId();
        CheckoutQuoteSnapshot next = snapshot(original + "-new", sample.skuId(), 91);
        service.reserve(sample.userId(), sample.groupId() + "-new", sample.groupId(), next, List.of(sample.orderId()));
        assertPrice(jdbc, sample, next.quoteId(), 91, 2);

        rejectReservation(activity, service, sample, sample.groupId() + "-new",
                snapshot(original + "-rejected", sample.skuId(), 81));
        assertPrice(jdbc, sample, next.quoteId(), 91, 2);
        assertEquals(1, count(jdbc, "SELECT COUNT(*) FROM order_item_commercial_price_history "
                + "WHERE order_item_id=? AND quote_id=? AND price_json->>'$.effectivePriceFee'='101'",
                sample.itemId(), original));
        System.out.println("SETTLEMENT_MYSQL mode=candidate replacement=preserved-history rejectedReplacement=rolled-back");
    }

    private void rejectReservation(ActivityTransactionFeignClient activity, ServiceInvoker service,
                                   CaseData data, String source, CheckoutQuoteSnapshot snapshot) {
        reset(activity);
        when(activity.reserve(any())).thenReturn(ServerResponseEntity.fail("SERVICE_UNAVAILABLE", "test failure"));
        ApiV1Exception failure = assertThrows(ApiV1Exception.class, () -> service.reserve(data.userId(),
                data.groupId() + "-rejected", source, snapshot, List.of(data.orderId())));
        assertEquals("SERVICE_UNAVAILABLE", failure.getCode());
        verify(activity).reserve(any());
    }

    private WaveResult runWave(ServiceInvoker service, JdbcTemplate jdbc, String expectation, int waveNumber, int size)
            throws Exception {
        List<CaseData> cases = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            CaseData data = caseData(waveNumber, i);
            insertOrderItem(jdbc, data);
            cases.add(data);
        }

        CyclicBarrier start = new CyclicBarrier(size + 1);
        // Both versions wait at the identical SQL boundary. The old implementation has
        // already acquired gap locks by this point. No retry occurs inside the wave.
        BarrierJdbcTemplate barrierJdbc = (BarrierJdbcTemplate) jdbc;
        barrierJdbc.setPriceInsertBarrier(new CyclicBarrier(size));
        int deadlocksBefore = deadlockCount(jdbc);
        ExecutorService executor = Executors.newFixedThreadPool(size);
        List<Future<Attempt>> futures = new ArrayList<>(size);
        try {
            for (CaseData data : cases) {
                futures.add(executor.submit(() -> {
                    start.await(45, TimeUnit.SECONDS);
                    try {
                        service.reserve(data.userId(), data.groupId(), null, data.snapshot(), List.of(data.orderId()));
                        return new Attempt(data, null);
                    } catch (Throwable failure) {
                        return new Attempt(data, failure);
                    }
                }));
            }
            start.await(45, TimeUnit.SECONDS);
            List<Attempt> attempts = new ArrayList<>(size);
            for (Future<Attempt> future : futures) attempts.add(future.get(75, TimeUnit.SECONDS));

            int deadlockDelta = deadlockCount(jdbc) - deadlocksBefore;
            int deadlocks = 0;
            int lockTimeouts = 0;
            int otherFailures = 0;
            List<CaseData> successCases = new ArrayList<>();
            for (Attempt attempt : attempts) {
                if (attempt.failure() == null) {
                    successCases.add(attempt.caseData());
                } else {
                    int mysqlCode = mysqlErrorCode(attempt.failure());
                    if (mysqlCode == 1213) deadlocks++;
                    else if (mysqlCode == 1205) lockTimeouts++;
                    else otherFailures++;
                }
            }

            List<Long> orderIds = cases.stream().map(CaseData::orderId).toList();
            String marks = String.join(",", java.util.Collections.nCopies(orderIds.size(), "?"));
            int priceRows = count(jdbc, "SELECT COUNT(*) FROM order_item_commercial_price WHERE order_id IN (" + marks + ")", orderIds.toArray());
            int historyRows = count(jdbc, "SELECT COUNT(*) FROM order_item_commercial_price_history h JOIN order_item i ON i.order_item_id=h.order_item_id WHERE i.order_id IN (" + marks + ")", orderIds.toArray());
            int ownerMismatches = count(jdbc, "SELECT COUNT(*) FROM order_item_commercial_price p LEFT JOIN order_item i ON i.order_item_id=p.order_item_id WHERE p.order_id IN (" + marks + ") AND (i.order_item_id IS NULL OR p.order_id<>i.order_id OR p.user_id<>i.user_id)", orderIds.toArray());
            int duplicateRows = count(jdbc, "SELECT COUNT(*)-COUNT(DISTINCT order_item_id) FROM order_item_commercial_price WHERE order_id IN (" + marks + ")", orderIds.toArray());

            WaveResult result = new WaveResult(waveNumber, size, successCases.size(), deadlocks, lockTimeouts,
                    otherFailures, deadlockDelta, priceRows, ownerMismatches, duplicateRows, historyRows, successCases);
            assertEquals(0, result.otherFailures(), "unexpected failure during price insert");
            assertEquals(result.successes(), result.priceRows(), "only committed attempts may have price rows");
            assertEquals(0, result.ownerMismatches(), "each stored fact must match its actual order and user");
            assertEquals(0, result.duplicateRows(), "there must be no duplicate price facts");
            assertEquals(result.priceRows(), result.historyRows(), "each committed first fact must have its history row");
            if (expectation.equals("candidate")) {
                assertEquals(size, result.successes(), "all candidate first writes must commit");
                assertEquals(0, result.deadlockDelta(), "no candidate wave should add deadlocks");
            }
            return result;
        } finally {
            barrierJdbc.setPriceInsertBarrier(null);
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(Duration.ofSeconds(15).toMillis(), TimeUnit.MILLISECONDS),
                    "worker pool did not stop after the isolated wave");
        }
    }

    private ServiceInvoker newServiceInvoker(JdbcTemplate jdbc, DriverManagerDataSource dataSource,
                                              ActivityTransactionFeignClient activity, String expectation) throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        Object target;
        Class<?> serviceType;
        URLClassLoader baselineLoader = null;
        Path baselineClasses = null;
        if (expectation.equals("baseline")) {
            Path source = Path.of(requiredEnv("MORROW_SETTLEMENT_TEST_BASELINE_SOURCE")).toAbsolutePath().normalize();
            assertTrue(Files.isRegularFile(source), "baseline source extracted from git show must exist");
            Path compilerRoot = Files.createTempDirectory(Path.of(requiredEnv("MORROW_SETTLEMENT_RUNTIME_ROOT")).toAbsolutePath(),
                    "settlement-mysql-baseline-classes-");
            baselineClasses = compilerRoot;
            Path packageDir = compilerRoot.resolve("com/mall4j/cloud/order/service");
            Files.createDirectories(packageDir);
            Path sourceCopy = packageDir.resolve("CommercialSettlementService.java");
            Files.copy(source, sourceCopy);
            var compiler = ToolProvider.getSystemJavaCompiler();
            assertNotNull(compiler, "a JDK 17 compiler is required for the read-only baseline comparison");
            int compileResult = compiler.run(null, null, null, "-proc:none", "-encoding", "UTF-8", "-classpath",
                    System.getProperty("java.class.path"), "-d", compilerRoot.toString(), sourceCopy.toString());
            assertEquals(0, compileResult, "git-show baseline CommercialSettlementService must compile against this test build");
            baselineLoader = new BaselineClassLoader(compilerRoot.toUri().toURL(), getClass().getClassLoader(), SERVICE_CLASS);
            serviceType = Class.forName(SERVICE_CLASS, true, baselineLoader);
        } else {
            serviceType = CommercialSettlementService.class;
        }

        target = serviceType.getConstructor(JdbcTemplate.class, ActivityTransactionFeignClient.class, ObjectMapper.class)
                .newInstance(jdbc, activity, objectMapper);
        Method reserve = serviceType.getMethod("reserve", long.class, String.class, String.class,
                CheckoutQuoteSnapshot.class, List.class);
        TransactionAttribute attribute = new AnnotationTransactionAttributeSource().getTransactionAttribute(reserve, serviceType);
        assertNotNull(attribute, "reserve must retain its Spring transactional boundary");
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(attribute.getPropagationBehavior());
        transaction.setIsolationLevel(attribute.getIsolationLevel());
        transaction.setTimeout(attribute.getTimeout());
        transaction.setReadOnly(attribute.isReadOnly());
        URLClassLoader loaderToClose = baselineLoader;
        return new ServiceInvoker(target, reserve, transaction, loaderToClose, baselineClasses);
    }

    private void verifyIsolatedMySql(JdbcTemplate jdbc, String expectedSchema, int expectedPort) {
        Map<String, Object> row = jdbc.queryForMap("SELECT VERSION() AS version, DATABASE() AS schema_name, @@port AS port, @@bind_address AS bind_address, @@datadir AS datadir, @@transaction_isolation AS isolation_name");
        assertTrue(String.valueOf(row.get("version")).startsWith("8.0."), "probe requires actual MySQL 8.0");
        assertEquals(expectedSchema, row.get("schema_name"));
        assertEquals(expectedPort, ((Number) row.get("port")).intValue());
        assertEquals("127.0.0.1", row.get("bind_address"));
        assertEquals("REPEATABLE-READ", String.valueOf(row.get("isolation_name")).toUpperCase(),
                "baseline environment must retain MySQL's observed default RR isolation");
        Path runtime = Path.of(requiredEnv("MORROW_SETTLEMENT_RUNTIME_ROOT")).toAbsolutePath().normalize();
        Path dataDir = Path.of(String.valueOf(row.get("datadir"))).toAbsolutePath().normalize();
        assertTrue(dataDir.startsWith(runtime) && dataDir.toString().contains("settlement-mysql-"),
                "MySQL datadir must be owned by this probe under infra/local/.runtime");
    }

    private void createIsolatedSchema(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS order_item (order_item_id BIGINT NOT NULL, order_id BIGINT NOT NULL, user_id BIGINT NOT NULL, sku_id BIGINT NOT NULL, `count` INT NOT NULL, PRIMARY KEY(order_item_id), KEY idx_order_id(order_id), KEY idx_sku_id(sku_id), KEY idx_user_id(user_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS order_item_commercial_price (order_item_id BIGINT NOT NULL, order_id BIGINT NOT NULL, user_id BIGINT NOT NULL, quote_id VARCHAR(80) NOT NULL, price_json JSON NOT NULL, PRIMARY KEY(order_item_id), KEY idx_commercial_order(order_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS order_item_commercial_price_history (quote_id VARCHAR(80) NOT NULL, order_item_id BIGINT NOT NULL, price_json JSON NOT NULL, created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)), PRIMARY KEY(quote_id,order_item_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("DELETE FROM order_item_commercial_price_history");
        jdbc.execute("DELETE FROM order_item_commercial_price");
        jdbc.execute("DELETE FROM order_item");
    }

    private CaseData caseData(int wave, int sequence) {
        long itemId = 20_000_000_000L + wave * 1_000_000L + sequence * 10L;
        long orderId = 30_000_000_000L + wave * 1_000_000L + sequence;
        long userId = 40_000_000L + wave * 1_000L + sequence;
        long skuId = 50_000_000L + wave * 1_000L + sequence;
        String quoteId = "mysql-price-" + wave + "-" + sequence;
        String groupId = "mysql-group-" + wave + "-" + sequence;
        return new CaseData(userId, groupId, orderId, itemId, skuId, snapshot(quoteId, skuId, 101));
    }

    private CheckoutQuoteSnapshot snapshot(String quoteId, long skuId, long fee) {
        CommercialPrice fact = new CommercialPrice(Long.toString(skuId), "77", fee, null, null,
                null, null, null, null, fee, "BASE");
        CheckoutQuoteSnapshot.Item item = new CheckoutQuoteSnapshot.Item(null, "9001", Long.toString(skuId),
                "synthetic", "synthetic", "https://test.invalid/item", 1, fee, fee, 10, "BASE", fact);
        CheckoutQuoteSnapshot.Shop shop = new CheckoutQuoteSnapshot.Shop("77", "synthetic", List.of(item),
                fee, 0, 0, 0, fee);
        return new CheckoutQuoteSnapshot(quoteId, "synthetic-submit-token", "88",
                List.of(), List.of(shop), fee, 0, 0, 0, fee, List.of(), 0, Map.of(), Map.of(),
                "CART", null, List.of(), null);
    }

    private void insertOrderItem(JdbcTemplate jdbc, CaseData data) {
        jdbc.update("INSERT INTO order_item(order_item_id,order_id,user_id,sku_id,`count`) VALUES(?,?,?,?,1)",
                data.itemId(), data.orderId(), data.userId(), data.skuId());
    }

    private int deadlockCount(JdbcTemplate jdbc) {
        Integer result = jdbc.queryForObject("SELECT COALESCE((SELECT COUNT FROM information_schema.innodb_metrics WHERE name='lock_deadlocks'),0)", Integer.class);
        return result == null ? 0 : result;
    }

    private int count(JdbcTemplate jdbc, String sql, Object... args) {
        Integer result = jdbc.queryForObject(sql, Integer.class, args);
        return result == null ? 0 : result;
    }

    private int mysqlErrorCode(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof SQLException sql) return sql.getErrorCode();
            current = current.getCause();
        }
        return -1;
    }

    private String requiredEnv(String key) {
        String value = System.getenv(key);
        assertNotNull(value, key + " is required for explicit MySQL mode");
        assertFalse(value.isBlank(), key + " must not be blank");
        return value;
    }

    private record CaseData(long userId, String groupId, long orderId, long itemId, long skuId,
                            CheckoutQuoteSnapshot snapshot) { }
    private record Attempt(CaseData caseData, Throwable failure) { }
    private record WaveResult(int number, int attempted, int successes, int deadlocks, int lockTimeouts,
                              int otherFailures, int deadlockDelta, int priceRows, int ownerMismatches,
                              int duplicateRows, int historyRows, List<CaseData> successCases) {
        int failures() { return attempted - successes; }
    }

    private static final class ServiceInvoker implements AutoCloseable {
        private final Object target;
        private final Method reserve;
        private final TransactionTemplate transaction;
        private final URLClassLoader sourceLoader;
        private final Path baselineClasses;

        private ServiceInvoker(Object target, Method reserve, TransactionTemplate transaction, URLClassLoader sourceLoader,
                               Path baselineClasses) {
            this.target = target;
            this.reserve = reserve;
            this.transaction = transaction;
            this.sourceLoader = sourceLoader;
            this.baselineClasses = baselineClasses;
        }

        void reserve(long user, String group, String source, CheckoutQuoteSnapshot snapshot, List<Long> orders) {
            transaction.executeWithoutResult(status -> {
                try {
                    reserve.invoke(target, user, group, source, snapshot, orders);
                } catch (InvocationTargetException wrapped) {
                    Throwable cause = wrapped.getCause();
                    if (cause instanceof RuntimeException runtime) throw runtime;
                    if (cause instanceof Error error) throw error;
                    throw new IllegalStateException(cause);
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }

        @Override public void close() throws IOException {
            if (sourceLoader != null) sourceLoader.close();
            if (baselineClasses != null && Files.exists(baselineClasses)) {
                try (var paths = Files.walk(baselineClasses)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    private static final class BaselineClassLoader extends URLClassLoader {
        private final String childFirstClass;
        private BaselineClassLoader(URL source, ClassLoader parent, String childFirstClass) {
            super(new URL[]{source}, parent);
            this.childFirstClass = childFirstClass;
        }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(childFirstClass)) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) loaded = findClass(name);
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }
    }

    private static final class BarrierJdbcTemplate extends JdbcTemplate {
        private final AtomicReference<CyclicBarrier> priceInsertBarrier = new AtomicReference<>();
        private BarrierJdbcTemplate(DriverManagerDataSource source) { super(source); }
        void setPriceInsertBarrier(CyclicBarrier barrier) { priceInsertBarrier.set(barrier); }

        @Override public int update(String sql, Object... args) {
            CyclicBarrier barrier = priceInsertBarrier.get();
            if (barrier != null && sql.startsWith("INSERT INTO order_item_commercial_price(")) {
                try {
                    barrier.await(60, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new IllegalStateException("first-price insert barrier failed", failure);
                }
            }
            return super.update(sql, args);
        }
    }
}
