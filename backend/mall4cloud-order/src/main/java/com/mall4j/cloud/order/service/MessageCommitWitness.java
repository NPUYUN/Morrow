package com.mall4j.cloud.order.service;

import io.seata.core.context.RootContext;
import io.seata.rm.datasource.ConnectionProxy;
import io.seata.spring.annotation.GlobalLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;

@Component
public class MessageCommitWitness {
    private final JdbcTemplate jdbc;
    public MessageCommitWitness(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    @GlobalLock(lockRetryTimes=0)
    @Transactional(propagation=Propagation.REQUIRES_NEW,rollbackFor=Exception.class)
    public boolean committed(String key,String xid) {
        if(RootContext.inGlobalTransaction() || !RootContext.requireGlobalLock()) throw new IllegalStateException("Global lock required");
        var source=Objects.requireNonNull(jdbc.getDataSource()); var connection=DataSourceUtils.getConnection(source);
        try {
            if(!(DataSourceUtils.getTargetConnection(connection) instanceof ConnectionProxy)) throw new IllegalStateException("AT datasource required");
            var rows=jdbc.queryForList("SELECT event_key FROM order_consumer_message_outbox WHERE event_key=? AND global_xid=? AND status='PENDING_GLOBAL' FOR UPDATE",key,xid);
            return rows.size()==1 && jdbc.queryForObject("SELECT COUNT(*) FROM undo_log WHERE xid=?",Long.class,xid)==0;
        } finally { DataSourceUtils.releaseConnection(connection,source); }
    }
}
