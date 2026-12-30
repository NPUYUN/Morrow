package com.mall4j.cloud.order.service;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.SQLException;

/** Prevent duplicate cancellation claims from holding shared index locks during aftersale creation. */
@Component
public class PaidCancellationMutex {
    private static final Logger LOG = LoggerFactory.getLogger(PaidCancellationMutex.class);
    private static final int WAIT_SECONDS = 3;
    private final JdbcTemplate jdbc;

    public PaidCancellationMutex(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void acquire(long userId) {
        if (userId <= 0 || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        // Same-user requests may share either of the outer and derived inner business keys.
        String name = "morrow.cancel.user:" + userId;
        jdbc.execute((ConnectionCallback<Void>) callbackConnection -> {
            Connection connection = DataSourceUtils.getTargetConnection(callbackConnection);
            for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                if (synchronization instanceof Held held && held.connection == connection && held.name.equals(name)) {
                    return null;
                }
            }
            try (var statement = connection.prepareStatement("SELECT GET_LOCK(?, ?)")) {
                statement.setString(1, name);
                statement.setInt(2, WAIT_SECONDS);
                try (var result = statement.executeQuery()) {
                    if (!result.next() || result.getInt(1) != 1 || result.wasNull()) {
                        throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                    }
                }
            } catch (SQLException uncertain) {
                // A lost response could mean this connection acquired the lock. Never pool it.
                discard(connection);
                throw uncertain;
            }
            TransactionSynchronizationManager.registerSynchronization(new Held(connection, name));
            return null;
        });
    }

    private static final class Held implements TransactionSynchronization {
        private final Connection connection;
        private final String name;
        private Held(Connection connection, String name) { this.connection = connection; this.name = name; }

        @Override public void afterCompletion(int status) {
            // Use the captured physical session even after MyBatis has closed its SqlSession.
            // Returning a JDBC connection to Hikari does not release MySQL named locks.
            try (var statement = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                statement.setString(1, name);
                try (var result = statement.executeQuery()) {
                    if (!result.next() || result.getInt(1) != 1 || result.wasNull()) {
                        throw new SQLException("Cancellation mutex ownership lost");
                    }
                }
            } catch (SQLException | RuntimeException failure) {
                LOG.error("Could not release cancellation mutex", failure);
                discard(connection);
            }
        }
    }

    private static void discard(Connection connection) {
        try { connection.abort(Runnable::run); }
        catch (SQLException | RuntimeException failure) {
            LOG.error("Could not abort cancellation mutex connection", failure);
        }
    }
}
