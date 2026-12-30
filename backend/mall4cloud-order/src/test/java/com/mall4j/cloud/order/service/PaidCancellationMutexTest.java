package com.mall4j.cloud.order.service;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaidCancellationMutexTest {
    final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    final Connection connection=mock(Connection.class);
    final PaidCancellationMutex mutex=new PaidCancellationMutex(jdbc);

    @AfterEach void clear() {
        if(TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private void transaction() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        when(jdbc.execute(any(ConnectionCallback.class))).thenAnswer(c->((ConnectionCallback<?>)c.getArgument(0)).doInConnection(connection));
    }

    private PreparedStatement query(String sql,int answer) throws SQLException {
        var statement=mock(PreparedStatement.class);var result=mock(ResultSet.class);
        when(connection.prepareStatement(sql)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(result);when(result.next()).thenReturn(true);when(result.getInt(1)).thenReturn(answer);
        return statement;
    }

    @Test void rejectsOutsideATransactionBeforeAcquiringAConnection() {
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->mutex.acquire(1)).getCode());
        verifyNoInteractions(jdbc);
    }

    @Test void failedAcquisitionNeverReleasesSomeoneElsesLock() throws Exception {
        transaction();query("SELECT GET_LOCK(?, ?)",0);
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->mutex.acquire(1)).getCode());
        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
        verify(connection,never()).abort(any());
        verify(connection,never()).prepareStatement("SELECT RELEASE_LOCK(?)");
    }

    @Test void releaseFailureAbortsThePhysicalSessionInsteadOfReturningAnOwnedLockToThePool() throws Exception {
        transaction();query("SELECT GET_LOCK(?, ?)",1);query("SELECT RELEASE_LOCK(?)",0);
        mutex.acquire(1);
        for(var synchronization:TransactionSynchronizationManager.getSynchronizations()) synchronization.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        verify(connection).abort(any());
        verify(connection,never()).close();
    }

    @Test void uncertainAcquisitionAbortsTheConnection() throws Exception {
        transaction();var statement=query("SELECT GET_LOCK(?, ?)",1);
        when(statement.executeQuery()).thenThrow(new SQLException("connection lost"));
        assertThrows(Exception.class,()->mutex.acquire(1));
        verify(connection).abort(any());
        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
    }
}
