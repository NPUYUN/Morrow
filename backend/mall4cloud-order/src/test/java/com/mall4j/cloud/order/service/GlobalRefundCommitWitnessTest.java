package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import io.seata.common.holder.ObjectHolder;
import io.seata.core.context.RootContext;
import io.seata.rm.datasource.ConnectionProxy;
import io.seata.spring.boot.autoconfigure.SeataCoreEnvironmentPostProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.env.MockEnvironment;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GlobalRefundCommitWitnessTest {
    @BeforeAll static void initializeStandaloneSeataConfiguration(){
        // ConnectionProxy has a ConfigurationFactory static initializer. In a real
        // application Boot has already supplied this environment to Seata; a plain
        // Mockito test must provide it before initializing/mock-instrumenting the class.
        if(ObjectHolder.INSTANCE.getObject("springConfigurableEnvironment")==null){
            ObjectHolder.INSTANCE.setObject("springConfigurableEnvironment",new MockEnvironment()
                    .withProperty("seata.config.type","file").withProperty("seata.registry.type","file"));
        }
        SeataCoreEnvironmentPostProcessor.init();
    }

    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final DataSource dataSource=mock(DataSource.class);
    private final ConnectionProxy connection=mock(ConnectionProxy.class);
    private final GlobalRefundCommitWitness witness=new GlobalRefundCommitWitness(jdbc);

    @BeforeEach void setup() throws Exception {
        RootContext.bindGlobalLockFlag();
        when(jdbc.getDataSource()).thenReturn(dataSource);
        when(dataSource.getConnection()).thenReturn(connection);
    }

    @AfterEach void clearContext(){RootContext.unbindGlobalLockFlag();RootContext.unbind();}

    @Test void ordinaryLocalReadCannotPretendToBeAGlobalCommitWitness(){
        RootContext.unbindGlobalLockFlag();
        assertThrows(IllegalStateException.class,()->witness.committed(row()));
        verifyNoInteractions(jdbc);
    }

    @Test void nonProxiedDatasourceFailsClosed() throws Exception {
        when(dataSource.getConnection()).thenReturn(mock(Connection.class));
        assertThrows(IllegalStateException.class,()->witness.committed(row()));
    }

    @Test void survivingMatchingInsertWithoutUndoLogIsTheCommitWitness(){
        givenRow(row());
        when(jdbc.queryForObject("SELECT COUNT(*) FROM undo_log WHERE xid=?",Long.class,"xid-904")).thenReturn(0L);
        assertTrue(witness.committed(row()));
        verify(jdbc).query(contains("FOR UPDATE"),any(RowMapper.class),eq("auth-904"));
    }

    @Test void rollbackMissingRowAndMismatchedIntentNeverProvideACommitWitness(){
        givenRow(null);assertFalse(witness.committed(row()));
        AftersaleRefundOutbox actual=row();actual.setGlobalXid("another-xid");
        givenRow(actual);assertFalse(witness.committed(row()));
        actual=row();actual.setStatus("CANCELLED");givenRow(actual);assertFalse(witness.committed(row()));
        actual=row();actual.setBusinessKey("aftersale:another");givenRow(actual);assertFalse(witness.committed(row()));
        verify(jdbc,never()).queryForObject(anyString(),eq(Long.class),anyString());
    }

    @Test void pendingUndoOrGlobalLockConflictCannotReleaseTheRefund(){
        givenRow(row());
        when(jdbc.queryForObject("SELECT COUNT(*) FROM undo_log WHERE xid=?",Long.class,"xid-904")).thenReturn(1L);
        assertFalse(witness.committed(row()));
        when(jdbc.query(anyString(),any(RowMapper.class),eq("auth-904")))
                .thenThrow(new CannotAcquireLockException("Global transaction still holds this row"));
        assertThrows(CannotAcquireLockException.class,()->witness.committed(row()));
    }

    @SuppressWarnings("unchecked") private void givenRow(AftersaleRefundOutbox row){
        when(jdbc.query(anyString(),any(RowMapper.class),eq("auth-904"))).thenReturn(row==null?List.of():List.of(row));
    }
    private AftersaleRefundOutbox row(){
        AftersaleRefundOutbox row=new AftersaleRefundOutbox();row.setAuthorizationId("auth-904");
        row.setBusinessKey("aftersale:904");row.setStatus("PENDING_GLOBAL");row.setGlobalXid("xid-904");return row;
    }
}
