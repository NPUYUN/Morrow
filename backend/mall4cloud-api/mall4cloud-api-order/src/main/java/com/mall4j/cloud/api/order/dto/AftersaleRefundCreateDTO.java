package com.mall4j.cloud.api.order.dto;

import java.io.Serializable;

/** The order service passes identifiers only; payment always re-reads amounts from the order authorization. */
public record AftersaleRefundCreateDTO(String businessKey, String authorizationId) implements Serializable { }
