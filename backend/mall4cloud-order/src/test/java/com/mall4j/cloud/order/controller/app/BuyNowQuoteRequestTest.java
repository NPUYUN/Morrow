package com.mall4j.cloud.order.controller.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.service.checkout.CheckoutRequestValidation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BuyNowQuoteRequestTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void acceptsOnlyStringIdsAndIntegralJsonCount() throws Exception {
        BuyNowQuoteRequest request = mapper.readValue(
                "{\"skuId\":\"9223372036854775807\",\"count\":999,\"addressId\":\"9\"}",
                BuyNowQuoteRequest.class);
        CheckoutRequestValidation.validateBuyNow(request);

        assertEquals("9223372036854775807", request.getSkuId());
        assertEquals(999L, request.getCount());
        rejects(mapper.readValue("{\"skuId\":1001,\"count\":1,\"addressId\":\"9\"}", BuyNowQuoteRequest.class));
        rejects(mapper.readValue("{\"skuId\":\"1001\",\"count\":\"1\",\"addressId\":\"9\"}", BuyNowQuoteRequest.class));
        rejects(mapper.readValue("{\"skuId\":\"1001\",\"count\":1.5,\"addressId\":\"9\"}", BuyNowQuoteRequest.class));
    }

    @Test
    void validatesLongBoundariesRequiredFieldsAndCountRange() throws Exception {
        for (String skuId : new String[]{"0", "-1", "9223372036854775808", "abc"}) {
            BuyNowQuoteRequest request = request(skuId, 1, "9");
            assertEquals("VALIDATION_FAILED", assertThrows(CheckoutException.class,
                    () -> CheckoutRequestValidation.validateBuyNow(request)).getReason());
        }
        for (long count : new long[]{0, 1000}) {
            assertEquals("VALIDATION_FAILED", assertThrows(CheckoutException.class,
                    () -> CheckoutRequestValidation.validateBuyNow(request("1001", count, "9"))).getReason());
        }
        assertThrows(CheckoutException.class,
                () -> CheckoutRequestValidation.validateBuyNow(request("1001", 1, "9223372036854775808")));
    }

    @Test
    void capturesClientPriceAndIdentityFieldsAsUnknown() throws Exception {
        BuyNowQuoteRequest request = mapper.readValue(
                "{\"skuId\":\"1001\",\"count\":1,\"addressId\":\"9\",\"shopId\":\"7\",\"spuId\":\"101\",\"priceFee\":1}",
                BuyNowQuoteRequest.class);
        assertEquals(java.util.List.of("priceFee", "shopId", "spuId"), request.getUnknownFields());
        CheckoutException error = assertThrows(CheckoutException.class,
                () -> CheckoutRequestValidation.rejectUnknownFields(request));
        assertEquals("VALIDATION_FAILED", error.getReason());
    }

    private BuyNowQuoteRequest request(String skuId, long count, String addressId) {
        BuyNowQuoteRequest request = new BuyNowQuoteRequest();
        request.setSkuId(skuId);
        request.setCount(count);
        request.setAddressId(addressId);
        return request;
    }

    private void rejects(BuyNowQuoteRequest request) {
        CheckoutException error = assertThrows(CheckoutException.class,
                () -> CheckoutRequestValidation.validateBuyNow(request));
        assertEquals("VALIDATION_FAILED", error.getReason());
    }
}
