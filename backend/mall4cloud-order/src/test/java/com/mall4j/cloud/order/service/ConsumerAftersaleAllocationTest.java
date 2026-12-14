package com.mall4j.cloud.order.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ConsumerAftersaleAllocationTest {
    @Test
    void partialRefundAmountsUseStableFenAllocationAcrossQuantityRanges() {
        long paidGoodsFee = 27_800;
        long first = ConsumerAftersaleService.feeForUnitRange(paidGoodsFee, 3, 0, 1);
        long second = ConsumerAftersaleService.feeForUnitRange(paidGoodsFee, 3, 1, 1);
        long last = ConsumerAftersaleService.feeForUnitRange(paidGoodsFee, 3, 2, 1);

        assertEquals(9_267L, first);
        assertEquals(9_267L, second);
        assertEquals(9_266L, last);
        assertEquals(paidGoodsFee, first + second + last);
        assertEquals(18_534L, ConsumerAftersaleService.feeForUnitRange(paidGoodsFee, 3, 0, 2));
        assertEquals(18_533L, ConsumerAftersaleService.feeForUnitRange(paidGoodsFee, 3, 1, 2));
    }
}
