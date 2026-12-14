package com.mall4j.cloud.product.dto;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CatalogManagementWriteTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void decimalStringIdsRemainExactAndLegacyIntegerTokensAreAccepted() throws Exception {
        var category = mapper.readValue("{\"categoryId\":\"9007199254740993\",\"parentId\":0,\"imgFileId\":\"9223372036854775807\",\"version\":1,\"seq\":0,\"status\":1}", CatalogManagementWrite.Category.class);
        assertEquals(9007199254740993L, category.categoryId()); assertEquals(0L, category.parentId());
        assertEquals(Long.MAX_VALUE, category.imgFileId());
        var attribute = mapper.readValue("{\"attrId\":8,\"categoryIds\":[\"9007199254740993\",2],\"values\":[\"A\"],\"searchable\":false}", CatalogManagementWrite.Attribute.class);
        assertEquals(8L, attribute.attrId()); assertEquals(9007199254740993L, attribute.categoryIds().get(0));
    }

    @Test void fractionalScientificBooleanAndOverflowIdsCannotBeCoerced() {
        for (String id : new String[]{"1.2", "1.0", "1e2", "true", "\"1.2\"", "\"01\"", "9223372036854775808", "\"9223372036854775808\""}) {
            assertThrows(JsonMappingException.class, () -> mapper.readValue("{\"parentId\":" + id + "}", CatalogManagementWrite.Category.class), id);
            assertThrows(JsonMappingException.class, () -> mapper.readValue("{\"categoryIds\":[" + id + "]}", CatalogManagementWrite.Attribute.class), id);
        }
    }

    @Test void versionsStateSequenceBooleansAndTextHaveStrictJsonTypes() {
        for (String field : new String[]{"version", "status", "seq"}) for (String value : new String[]{"1.2", "1.0", "true", "\"1\""})
            assertThrows(JsonMappingException.class, () -> mapper.readValue("{\"" + field + "\":" + value + "}", CatalogManagementWrite.Category.class));
        for (String value : new String[]{"1", "\"false\"", "0"})
            assertThrows(JsonMappingException.class, () -> mapper.readValue("{\"searchable\":" + value + "}", CatalogManagementWrite.Attribute.class));
        assertThrows(JsonMappingException.class, () -> mapper.readValue("{\"name\":123}", CatalogManagementWrite.Brand.class));
        assertThrows(JsonMappingException.class, () -> mapper.readValue("{\"values\":[1]}", CatalogManagementWrite.Attribute.class));
    }
}
