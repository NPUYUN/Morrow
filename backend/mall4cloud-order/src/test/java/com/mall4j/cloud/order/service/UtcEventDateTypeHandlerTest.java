package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.UtcEventDateTypeHandler;
import org.junit.jupiter.api.Test;
import java.sql.ResultSet;
import java.time.*;
import java.util.TimeZone;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class UtcEventDateTypeHandlerTest {
    @Test void utcSqlEventIsNotShiftedByTheApplicationTimezone() throws Exception {
        var previous=TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
            var row=mock(ResultSet.class);when(row.getObject("pay_time",LocalDateTime.class)).thenReturn(LocalDateTime.of(2026,12,11,14,0));
            assertEquals(Instant.parse("2026-12-11T14:00:00Z"),new UtcEventDateTypeHandler().getNullableResult(row,"pay_time").toInstant());
            when(row.getObject("pay_time",LocalDateTime.class)).thenReturn(null);
            assertNull(new UtcEventDateTypeHandler().getNullableResult(row,"pay_time"));
        } finally { TimeZone.setDefault(previous); }
    }
}
