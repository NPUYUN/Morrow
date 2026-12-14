package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.Map;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

class CheckoutExpiryRecoveryTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final CheckoutMapper checkout=mock(CheckoutMapper.class);
    private final CheckoutReplacementService replacement=mock(CheckoutReplacementService.class);
    private final CheckoutExpiryRecovery recovery=new CheckoutExpiryRecovery(jdbc,checkout,replacement);
    private CheckoutPaymentGroupVO group;
    @BeforeEach void setup() {
        when(jdbc.queryForList(anyString(),eq(9L))).thenReturn(List.of(Map.of("user_id",7L,"version",3L,"legacy_due",true)));
        group=new CheckoutPaymentGroupVO();group.setPaymentGroupId("group");group.setUserId(7L);group.setStatus("FROZEN");
        group.setExpiresAtEpochMs(System.currentTimeMillis()-1000);
        when(checkout.getPaymentGroupByOrder(9L,7L)).thenReturn(group);
    }
    @Test void unresolvedExpiryRetainsTheOriginalOrderAndPropagatesRetry() {
        when(replacement.cancelAndRecompose(7L,9L,3L)).thenThrow(new CheckoutException("PAYMENT_RESULT_UNKNOWN","unknown"));
        assertEquals("PAYMENT_RESULT_UNKNOWN",assertThrows(CheckoutException.class,()->recovery.expire(List.of(9L))).getReason());
        verify(jdbc,never()).update(anyString(),any(Object[].class));
        verify(replacement).cancelAndRecompose(7L,9L,3L);
    }
    @Test void duplicateExpiryUsesTheFencedOriginalCancellationOnce() {
        recovery.expire(List.of(9L,9L));
        verify(replacement).cancelAndRecompose(7L,9L,3L);
    }
    @Test void earlyDelayedMessageCannotCancelBeforeTheOriginalDeadline() {
        group.setExpiresAtEpochMs(System.currentTimeMillis()+60000);
        recovery.expire(List.of(9L));
        verifyNoInteractions(replacement);
    }
}
