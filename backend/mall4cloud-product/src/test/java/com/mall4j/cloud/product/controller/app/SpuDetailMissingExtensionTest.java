package com.mall4j.cloud.product.controller.app;

import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ProductAvailabilityService;
import com.mall4j.cloud.product.service.SkuService;
import com.mall4j.cloud.product.service.SpuService;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import com.mall4j.cloud.product.vo.consumer.ReviewSummaryVO;
import com.mall4j.cloud.product.vo.app.SpuAppVO;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SpuDetailMissingExtensionTest {

    @Test
    void returnsDetailWithZeroExtensionCountersWhenLegacyExtensionRowIsMissing() throws Exception {
        SpuController controller = new SpuController();
        SpuService spuService = mock(SpuService.class);
        SkuService skuService = mock(SkuService.class);
        ProductAvailabilityService availabilityService = mock(ProductAvailabilityService.class);
        ConsumerReviewService reviewService = mock(ConsumerReviewService.class);
        setField(controller, "spuService", spuService);
        setField(controller, "skuService", skuService);
        setField(controller, "productAvailabilityService", availabilityService);
        setField(controller, "consumerReviewService", reviewService);
        when(reviewService.summary(12L)).thenReturn(new ReviewSummaryVO(0, 0.0));

        SpuVO spu = new SpuVO();
        spu.setSpuId(12L);
        when(spuService.getBySpuId(12L)).thenReturn(spu);
        when(spuService.getSpuExtension(12L)).thenReturn(null);
        when(skuService.getSkuBySpuId(12L)).thenReturn(Collections.emptyList());
        ProductAvailabilityVO availability = new ProductAvailabilityVO();
        availability.setSaleStatus("OFF_SHELF");
        availability.setUnavailableReason("商品当前不可购买");
        when(availabilityService.getSpuSaleability(12L)).thenReturn(availability);

        ServerResponseEntity<SpuAppVO> response = controller.prodInfo(12L);

        assertTrue(response.isSuccess());
        assertEquals(0, response.getData().getTotalStock());
        assertEquals(0, response.getData().getSaleNum());
        assertEquals("OFF_SHELF", response.getData().getSaleStatus());
        assertEquals(0, response.getData().getReviewSummary().getCount());
        assertEquals(0.0, response.getData().getReviewSummary().getAverageRating());
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
