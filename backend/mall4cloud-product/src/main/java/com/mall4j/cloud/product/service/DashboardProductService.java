package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.product.vo.DashboardProductCountsVO;
import com.mall4j.cloud.common.constant.StatusEnum;
import com.mall4j.cloud.product.mapper.SpuMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** MySQL-backed product work queues. Status values follow the existing SPU lifecycle. */
@Service
public class DashboardProductService {
    @Autowired private SpuMapper spuMapper;

    public DashboardProductCountsVO merchantCounts(Long shopId) {
        if (shopId == null || shopId <= 0) throw new IllegalArgumentException("shopId must be positive");
        return counts(spuMapper.countDashboardProducts(StatusEnum.DISABLE.value(), shopId));
    }

    public DashboardProductCountsVO platformCounts() {
        return counts(spuMapper.countDashboardProducts(StatusEnum.WAIT_AUDIT.value(), null));
    }

    private DashboardProductCountsVO counts(long pendingProducts) {
        DashboardProductCountsVO result = new DashboardProductCountsVO();
        result.setPendingProducts(pendingProducts);
        return result;
    }
}
