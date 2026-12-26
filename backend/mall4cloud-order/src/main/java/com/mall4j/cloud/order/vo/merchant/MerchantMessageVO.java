package com.mall4j.cloud.order.vo.merchant;

public record MerchantMessageVO(String messageId, String scope, String eventCode, String title,
                                String content, String targetType, String targetId,
                                String createdAt, boolean read) { }
