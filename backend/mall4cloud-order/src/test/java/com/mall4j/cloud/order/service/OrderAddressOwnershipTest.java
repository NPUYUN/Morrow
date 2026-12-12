package com.mall4j.cloud.order.service;

import com.mall4j.cloud.common.order.vo.ShopCartOrderMergerVO;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.service.impl.OrderServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import static org.junit.jupiter.api.Assertions.*;

class OrderAddressOwnershipTest {
    @Test void publicAddressWithoutOwnerIsFrozenForTheTrustedCheckoutPrincipal() {
        var service=new OrderServiceImpl();var addresses=mock(OrderAddrService.class);
        ReflectionTestUtils.setField(service,"orderAddrService",addresses);
        var input=new ShopCartOrderMergerVO();input.setUserAddr(new UserAddrVO());
        RuntimeException stop=new RuntimeException("stop at persistence boundary");
        doAnswer(call->{OrderAddr frozen=call.getArgument(0);assertEquals(7L,frozen.getUserId());assertNull(frozen.getOrderAddrId());throw stop;}).when(addresses).save(any());
        assertSame(stop,assertThrows(RuntimeException.class,()->service.saveOrder(7L,input)));
        verify(addresses).save(any());
    }
}
