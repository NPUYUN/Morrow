package com.mall4j.cloud.rbac.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ManagementMenuInputTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void digitStringIdsPreserveAll64BitsAndIntegerEnumsRemainNumbers() throws Exception {
        var input = json.readValue("{\"menuId\":\"9223372036854775807\",\"parentId\":\"0\",\"sysType\":1,\"hidden\":0,\"seq\":10,\"status\":1,\"version\":2147483647}", ManagementMenuService.Input.class);
        assertEquals(Long.MAX_VALUE,input.menuId());
        assertEquals(0L,input.parentId());
        assertEquals(1,input.sysType());
        assertEquals(2147483647,input.version());
        assertEquals(10L,json.readValue("{\"menuId\":10}",ManagementMenuService.Input.class).menuId());
    }

    @Test void idsNeverTruncateFractionsOrAcceptInvalidNumericStrings() {
        for (String field : List.of("menuId","parentId")) {
            for (String value : List.of("1.2","1.0","1e1","\"1.2\"","\"1e1\"","\"01\"","\" 1 \"","true","[]","9223372036854775808","\"9223372036854775808\"")) {
                assertThrows(Exception.class, () -> json.readValue("{\""+field+"\":"+value+"}",ManagementMenuService.Input.class),field+"="+value);
            }
        }
    }

    @Test void versionsEnumsAndSequenceRejectFractionStringBooleanAndOverflow() {
        for (String field : List.of("sysType","hidden","seq","status","version")) {
            for (String value : List.of("1.2","1.0","1e1","\"1\"","true","2147483648","[]")) {
                assertThrows(Exception.class, () -> json.readValue("{\""+field+"\":"+value+"}",ManagementMenuService.Input.class),field+"="+value);
            }
        }
    }
}
