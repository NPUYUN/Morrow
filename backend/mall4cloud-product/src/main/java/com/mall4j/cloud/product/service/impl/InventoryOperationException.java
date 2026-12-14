package com.mall4j.cloud.product.service.impl;

public class InventoryOperationException extends RuntimeException {
    private final String code;
    public InventoryOperationException(String code, String message) {
        super(message);
        this.code = code;
    }
    public String getCode() { return code; }
}
