package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import io.seata.core.context.RootContext;
import io.seata.rm.datasource.ConnectionProxy;
import io.seata.spring.annotation.GlobalLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Connection;
import java.util.List;
import java.util.Objects;

/** Recovers a commit after Seata has purged the terminal transaction session. */
@Component
public class GlobalRefundCommitWitness {
    private final JdbcTemplate jdbc;

    public GlobalRefundCommitWitness(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /**
     * Finished alone does not distinguish a commit from rollback. The original AT transaction
     * inserted this row: after the TC confirms Finished, its survival without an undo record,
     * and a successful global-lock check, is the durable witness. A rollback removes the row.
     * This method must be called through its Spring proxy, outside any global transaction.
     */
    @GlobalLock(lockRetryTimes = 0)
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean committed(AftersaleRefundOutbox expected) {
        if (RootContext.inGlobalTransaction() || !RootContext.requireGlobalLock())
            throw new IllegalStateException("Commit witness requires Seata global-lock advice");
        if (expected == null || expected.getAuthorizationId() == null || expected.getBusinessKey() == null
                || expected.getGlobalXid() == null || expected.getGlobalXid().isBlank()) return false;
        var dataSource = Objects.requireNonNull(jdbc.getDataSource());
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            // Do not silently turn the distributed-lock witness into an ordinary local read
            // if a deployment accidentally disabled the Seata datasource proxy.
            if (!(DataSourceUtils.getTargetConnection(connection) instanceof ConnectionProxy))
                throw new IllegalStateException("Commit witness requires an AT datasource proxy");
            List<AftersaleRefundOutbox> rows = jdbc.query("""
                    SELECT outbox_id, authorization_id, business_key, status, global_xid
                    FROM order_aftersale_refund_outbox WHERE authorization_id=? FOR UPDATE
                    """, (rs, rowNum) -> {
                AftersaleRefundOutbox row = new AftersaleRefundOutbox();
                row.setAuthorizationId(rs.getString("authorization_id"));
                row.setBusinessKey(rs.getString("business_key")); row.setStatus(rs.getString("status"));
                row.setGlobalXid(rs.getString("global_xid")); return row;
            }, expected.getAuthorizationId());
            if (rows.size() != 1) return false;
            AftersaleRefundOutbox actual = rows.get(0);
            if (!"PENDING_GLOBAL".equals(actual.getStatus())
                    || !expected.getGlobalXid().equals(actual.getGlobalXid())
                    || !expected.getBusinessKey().equals(actual.getBusinessKey())) return false;
            Long undoRecords = jdbc.queryForObject("SELECT COUNT(*) FROM undo_log WHERE xid=?", Long.class,
                    expected.getGlobalXid());
            return undoRecords != null && undoRecords == 0;
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }
}
