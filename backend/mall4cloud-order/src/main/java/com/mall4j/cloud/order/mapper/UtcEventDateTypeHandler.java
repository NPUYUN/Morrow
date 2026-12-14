package com.mall4j.cloud.order.mapper;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Date;

/** These event columns are written with UTC_TIMESTAMP, independently of JDBC's
 * legacy connection timezone. Do not apply this handler to legacy local dates. */
public class UtcEventDateTypeHandler extends BaseTypeHandler<Date> {
    @Override public void setNonNullParameter(PreparedStatement statement,int index,Date value,JdbcType type) throws SQLException {
        statement.setObject(index,LocalDateTime.ofInstant(value.toInstant(),ZoneOffset.UTC));
    }
    private Date date(LocalDateTime value) { return value==null?null:Date.from(value.toInstant(ZoneOffset.UTC)); }
    @Override public Date getNullableResult(ResultSet result,String column) throws SQLException { return date(result.getObject(column,LocalDateTime.class)); }
    @Override public Date getNullableResult(ResultSet result,int column) throws SQLException { return date(result.getObject(column,LocalDateTime.class)); }
    @Override public Date getNullableResult(CallableStatement result,int column) throws SQLException { return date(result.getObject(column,LocalDateTime.class)); }
}
