package com.mall4j.cloud.api.user.dto;

/** Stable source event identity; only the authenticated insider bridge accepts this payload. */
public record ConsumerMessageEvent(String eventKey, Long userId, String type, String title,
                                   String content, String targetType, String targetId, String occurredAt) { }
