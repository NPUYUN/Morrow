package com.mall4j.cloud.product.controller;

import com.mall4j.cloud.api.product.dto.AftersaleStockRestockDTO;
import com.mall4j.cloud.api.product.feign.AftersaleStockRestockFeignClient;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.product.controller.feign.AftersaleStockRestockFeignController;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import static org.junit.jupiter.api.Assertions.*;

class AftersaleStockRestockControllerContractTest {
    @Test
    void internalClientAndControllerUseTheSameAuthenticatedRestockRoute() throws Exception {
        String declared = AftersaleStockRestockFeignClient.class.getMethod("restock", AftersaleStockRestockDTO.class)
                .getAnnotation(PostMapping.class).value()[0];
        String implemented = AftersaleStockRestockFeignController.class.getAnnotation(RequestMapping.class).value()[0]
                + AftersaleStockRestockFeignController.class.getMethod("restock", AftersaleStockRestockDTO.class)
                .getAnnotation(PostMapping.class).value()[0];
        assertEquals(declared, implemented);
        assertTrue(implemented.startsWith(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/"));
    }
}
