package com.mall4j.cloud.common.response.v1;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V1ErrorCatalogTest {
    private final V1ErrorCatalog catalog = new V1ErrorCatalog(new ObjectMapper());

    @Test
    void errorsUseTheContractStatusAndOperationCertainty() {
        assertEquals(409, catalog.status("OUT_OF_STOCK"));
        assertEquals("REJECTED", catalog.get("OUT_OF_STOCK").operationState());
        assertEquals(500, catalog.status("A00005"));
        assertEquals("UNKNOWN", catalog.get("A00005").operationState());
    }

    @Test
    void legacyOrderExpiryDoesNotClaimTheQuoteWasExpired() {
        assertEquals("ORDER_STATE_CONFLICT", catalog.normalizeLegacy("A03003"));
        assertTrue(catalog.get("A03003").operationState().equals("REJECTED"));
        assertEquals("A00005", catalog.normalizeLegacy("unexpected-secret-bearing-code"));
    }
}
