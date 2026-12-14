package com.mall4j.cloud.common.response.v1;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiContractSupportTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void onlyIdentifierPropertiesBecomeStrings() throws Exception {
        var payload = mapper.readTree("{\"orderId\":9223372036854775807,\"actualTotal\":12345,\"shopCouponIds\":{\"9910000000008\":9007199254740993},\"items\":[{\"skuId\":9007199254740993,\"count\":2}]}");
        var converted = ApiContractSupport.stringifyIdentifiers(payload, mapper);

        assertEquals("9223372036854775807", converted.get("orderId").asText());
        assertEquals(12345, converted.get("actualTotal").intValue());
        assertEquals("9007199254740993", converted.get("shopCouponIds").get("9910000000008").asText());
        assertEquals("9007199254740993", converted.get("items").get(0).get("skuId").asText());
        assertEquals(2, converted.get("items").get(0).get("count").intValue());
    }

    @Test
    void internalFeingEndpointsAreExcludedFromThePublicEnvelope() {
        org.junit.jupiter.api.Assertions.assertFalse(ApiContractSupport.isExternal("/mall4cloud_order/feign/order/list"));
        org.junit.jupiter.api.Assertions.assertTrue(ApiContractSupport.isExternal("/mall4cloud_order/p/myOrder/search_order"));
    }

    @Test
    void extractsLegacyNumericErrorIdsWithoutEchoingArbitraryText() {
        assertEquals(java.util.List.of("9001", "9002"), ApiContractSupport.relatedIds(java.util.List.of(9001L, 9002L, "token-secret"), mapper));
    }
}
