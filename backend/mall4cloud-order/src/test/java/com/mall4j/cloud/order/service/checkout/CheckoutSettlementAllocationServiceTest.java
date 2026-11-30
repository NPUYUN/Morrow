package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.order.model.OrderItem;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CheckoutSettlementAllocationServiceTest {
    @Test
    void largestRemainderKeepsExactIntegerFenAndStableTieBreak() {
        OrderItem late = item(22L);
        OrderItem early = item(11L);
        OrderItem last = item(33L);

        Map<Long, Long> allocation = CheckoutSettlementAllocationService.allocateGoodsFee(100,
                List.of(new CheckoutSettlementAllocationService.LineBasis(late, 100),
                        new CheckoutSettlementAllocationService.LineBasis(last, 100),
                        new CheckoutSettlementAllocationService.LineBasis(early, 100)));

        assertEquals(34L, allocation.get(11L));
        assertEquals(33L, allocation.get(22L));
        assertEquals(33L, allocation.get(33L));
        assertEquals(100L, allocation.values().stream().mapToLong(Long::longValue).sum());
    }

    @Test
    void discountAllocationCannotExceedGoodsOrInventMoney() {
        Map<Long, Long> allocation = CheckoutSettlementAllocationService.allocateGoodsFee(27_800,
                List.of(new CheckoutSettlementAllocationService.LineBasis(item(1L), 19_900),
                        new CheckoutSettlementAllocationService.LineBasis(item(2L), 10_000)));
        assertEquals(27_800L, allocation.values().stream().mapToLong(Long::longValue).sum());
        assertEquals(0L, CheckoutSettlementAllocationService.allocateGoodsFee(0,
                List.of(new CheckoutSettlementAllocationService.LineBasis(item(3L), 0))).get(3L));
        assertThrows(IllegalArgumentException.class, () -> CheckoutSettlementAllocationService.allocateGoodsFee(101,
                List.of(new CheckoutSettlementAllocationService.LineBasis(item(4L), 100))));
    }

    private OrderItem item(Long id) {
        OrderItem item = new OrderItem(); item.setOrderItemId(id); return item;
    }
}
