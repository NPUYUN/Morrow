package com.mall4j.cloud.order.vo.app;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Known checkout allocation values; null fields were never recorded in the historical snapshot. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record OrderAllocationSnapshotVO(String orderItemId,String skuId,Long goodsFee,Long shopCouponFee,
        Long platformCouponFee,Long pointsFee,Long payableGoodsFee,Integer rewardPoints,String unavailableReason) { }
