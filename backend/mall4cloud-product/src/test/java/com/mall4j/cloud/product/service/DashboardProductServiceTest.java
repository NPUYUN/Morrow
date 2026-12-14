package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.product.vo.DashboardProductCountsVO;
import com.mall4j.cloud.common.constant.StatusEnum;
import com.mall4j.cloud.product.mapper.SpuMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DashboardProductServiceTest {
    @Mock private SpuMapper spuMapper;
    @InjectMocks private DashboardProductService service;

    @Test
    void merchantQueueUsesDisabledStatusAndTokenShopScope() {
        when(spuMapper.countDashboardProducts(StatusEnum.DISABLE.value(), 301L)).thenReturn(4L);

        DashboardProductCountsVO result = service.merchantCounts(301L);

        assertEquals(4, result.getPendingProducts());
        verify(spuMapper).countDashboardProducts(0, 301L);
    }

    @Test
    void platformQueueUsesWaitAuditStatusAndAllowsARealEmptyQueue() {
        when(spuMapper.countDashboardProducts(StatusEnum.WAIT_AUDIT.value(), null)).thenReturn(0L);

        DashboardProductCountsVO result = service.platformCounts();

        assertEquals(0, result.getPendingProducts());
        verify(spuMapper).countDashboardProducts(3, null);
    }

    @Test
    void merchantQueryRequiresPositiveShopScope() {
        assertThrows(IllegalArgumentException.class, () -> service.merchantCounts(null));
        assertThrows(IllegalArgumentException.class, () -> service.merchantCounts(-4L));
        verifyNoInteractions(spuMapper);
    }
}
