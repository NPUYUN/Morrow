package com.mall4j.cloud.platform.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SiteSettingsInputTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void validIntegerVersionRetainsItsValue() throws Exception {
        var input=json.readValue("{\"key\":\"site.name\",\"value\":\"Morrow\",\"version\":2147483647}",SiteSettingsService.Input.class);
        assertEquals(2147483647,input.version());
    }

    @Test void versionCannotCoerceFractionStringBooleanOrOverflow() {
        for (String value : List.of("1.2","1.0","1e1","\"1\"","true","2147483648","[]")) {
            assertThrows(Exception.class,() -> json.readValue("{\"key\":\"site.name\",\"value\":\"Morrow\",\"version\":"+value+"}",SiteSettingsService.Input.class),value);
        }
    }
}
