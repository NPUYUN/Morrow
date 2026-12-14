package com.mall4j.cloud.leaf.feign;

import org.springframework.stereotype.Component;
import javax.sql.DataSource;

/** Database probe used by the single internally protected health controller. */
@Component
public class LeafHealthController {
    private final DataSource datasource;
    public LeafHealthController(DataSource datasource) { this.datasource=datasource; }

    public String databaseStatus() {
        try(var connection=datasource.getConnection();var statement=connection.createStatement()) {
            statement.setQueryTimeout(1);
            try(var result=statement.executeQuery("SELECT 1")) { return result.next()&&result.getInt(1)==1 ? "UP" : "DOWN"; }
        } catch(Exception unavailable) {
            // Keep driver details, connection information, and credentials inside the service.
            return "DOWN";
        }
    }
}
