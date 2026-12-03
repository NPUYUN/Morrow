package com.mall4j.cloud.product.util;

import com.mall4j.cloud.common.response.ServerResponseEntity;

/** Creates legacy envelopes with v1 catalog codes; ApiContractResponseAdvice builds the public envelope. */
public final class ProductResponseErrors {
    private ProductResponseErrors() { }

    public static <T> ServerResponseEntity<T> of(String code, String message) {
        ServerResponseEntity<T> response = new ServerResponseEntity<>();
        response.setCode(code);
        response.setMsg(message);
        return response;
    }
}
