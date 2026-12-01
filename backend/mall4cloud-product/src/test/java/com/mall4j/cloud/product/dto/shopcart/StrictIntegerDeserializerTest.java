package com.mall4j.cloud.product.dto.shopcart;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StrictIntegerDeserializerTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void acceptsOnlyAnIntegerWithinJavaIntegerRange() throws Exception {
        ChangeShopCartItemDTO dto = mapper.readValue("{\"spuId\":1,\"skuId\":2,\"count\":-1}", ChangeShopCartItemDTO.class);
        assertEquals(-1, dto.getCount());
        assertThrows(Exception.class, () -> mapper.readValue("{\"spuId\":1,\"skuId\":2,\"count\":1.5}", ChangeShopCartItemDTO.class));
        assertThrows(Exception.class, () -> mapper.readValue("{\"spuId\":1,\"skuId\":2,\"count\":2147483648}", ChangeShopCartItemDTO.class));
        assertThrows(Exception.class, () -> mapper.readValue("{\"spuId\":1,\"skuId\":2,\"count\":\"2\"}", ChangeShopCartItemDTO.class));
    }
}
