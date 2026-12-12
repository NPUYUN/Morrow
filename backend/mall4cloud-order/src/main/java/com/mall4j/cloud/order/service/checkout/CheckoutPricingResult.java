package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.common.order.vo.ShopCartOrderMergerVO;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;

public record CheckoutPricingResult(CheckoutQuoteSnapshot snapshot, ShopCartOrderMergerVO merger) { }
