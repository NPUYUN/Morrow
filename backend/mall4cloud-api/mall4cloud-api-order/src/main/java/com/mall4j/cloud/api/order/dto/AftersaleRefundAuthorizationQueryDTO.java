package com.mall4j.cloud.api.order.dto;

import java.io.Serializable;

/** Payment service lookup key for the immutable, approved order-side refund authorization. */
public record AftersaleRefundAuthorizationQueryDTO(String businessKey, String authorizationId)
        implements Serializable { }
