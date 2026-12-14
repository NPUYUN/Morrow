package com.mall4j.cloud.order.dto.merchant;

import java.util.Date;

public record MerchantOrderQueryCriteria(Long shopId, Integer status, Long orderId,
                                         Long keywordOrderId, String keyword,
                                         Date startsAt, Date endsAt, long offset, int pageSize) { }
