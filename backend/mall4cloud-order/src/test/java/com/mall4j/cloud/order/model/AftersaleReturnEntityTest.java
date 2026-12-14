package com.mall4j.cloud.order.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AftersaleReturnEntityTest {
    @Test void returnAddressSnapshotSurvivesSetterAndJsonRoundTrip() throws Exception {
        AftersaleReturnEntity row=new AftersaleReturnEntity();
        row.setReturnAddressJson("{\"addrId\":\"8100\",\"version\":3}");
        ObjectMapper mapper=new ObjectMapper();
        AftersaleReturnEntity loaded=mapper.readValue(mapper.writeValueAsString(row),AftersaleReturnEntity.class);
        assertEquals(row.getReturnAddressJson(),loaded.getReturnAddressJson());
        assertEquals("{\"addrId\":\"8100\",\"version\":3}",loaded.getReturnAddressJson());
    }
}
