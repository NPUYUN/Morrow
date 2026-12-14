package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.multishop.dto.ShopDetailDTO;
import com.mall4j.cloud.multishop.service.impl.ShopDetailServiceImpl;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ShopDirectCreationRetiredTest {
    @Test
    void legacyApplyAndCreateCannotOpenShopOrProvisionAnAccount() {
        ShopDetailServiceImpl service = new ShopDetailServiceImpl();
        ShopDetailDTO request = new ShopDetailDTO();
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class, () -> service.applyShop(request)).getCode());
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class, () -> service.createShop(request)).getCode());
    }
}
