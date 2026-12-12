package com.mall4j.cloud.order.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.mapper.*;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.service.checkout.FreightPricingService;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class OrderMaintenanceServiceTest {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);ConsumerOrderQueryMapper orders=mock(ConsumerOrderQueryMapper.class);CheckoutMapper checkout=mock(CheckoutMapper.class);AftersaleMapper after=mock(AftersaleMapper.class);OrderShippingMapper shipping=mock(OrderShippingMapper.class);PaymentRefundGuard refunds=mock(PaymentRefundGuard.class);UserAddrFeignClient users=mock(UserAddrFeignClient.class);OrderAddrService addresses=mock(OrderAddrService.class);FreightPricingService freight=mock(FreightPricingService.class);ConsumerOrderDetailService details=mock(ConsumerOrderDetailService.class);ObjectMapper json=new ObjectMapper();
    OrderMaintenanceService service=new OrderMaintenanceService(jdbc,orders,checkout,after,shipping,refunds,users,addresses,freight,details,json);
    @BeforeEach void setup(){var actor=new UserInfoInTokenBO();actor.setUserId(12L);actor.setSysType(0);AuthUserContext.set(actor);when(after.lockFulfillmentGuard(21L)).thenReturn(21L);}
    @AfterEach void cleanup(){AuthUserContext.clean();}
    @Test void foreignOrderCannotReadOrCopyAnAddress() throws Exception {assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,()->service.address(21,json.readTree("{\"addressId\":\"4\",\"version\":1,\"reason\":\"move\"}"))).getCode());verifyNoInteractions(users,addresses,freight);}
    @Test void unpaidRequiresClosingAndRequotingInsteadOfChangingSnapshot() throws Exception {var order=new Order();order.setVersion(1L);order.setStatus(1);when(orders.selectOwnedOrderForUpdate(21L,12L)).thenReturn(order);assertEquals("ADDRESS_CHANGE_REQUIRES_REQUOTE",assertThrows(ApiV1Exception.class,()->service.address(21,json.readTree("{\"addressId\":\"4\",\"version\":1,\"reason\":\"move\"}"))).getCode());verifyNoInteractions(users,addresses,freight);}
    @Test void shippedOrderCannotBeChangedEvenAtCurrentVersion() throws Exception {var order=new Order();order.setVersion(1L);order.setStatus(3);when(orders.selectOwnedOrderForUpdate(21L,12L)).thenReturn(order);assertEquals("ORDER_STATE_CONFLICT",assertThrows(ApiV1Exception.class,()->service.address(21,json.readTree("{\"addressId\":\"4\",\"version\":1,\"reason\":\"move\"}"))).getCode());verifyNoInteractions(users,addresses,freight);}
}
