package com.mall4j.cloud.order.vo.merchant;

/** Store-only note projection. It is deliberately separate from buyer-visible order models. */
public record MerchantOrderInternalNoteVO(String orderId, String note, int version, String updatedAt) { }
