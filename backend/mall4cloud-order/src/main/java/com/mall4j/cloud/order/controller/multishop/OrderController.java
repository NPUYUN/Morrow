package com.mall4j.cloud.order.controller.multishop;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderQueryRequest;
import com.mall4j.cloud.order.dto.merchant.ShipInput;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.service.MerchantOrderQueryService;
import com.mall4j.cloud.order.service.OrderAddrService;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.order.service.OrderShippingService;
import com.mall4j.cloud.order.vo.OrderAddrVO;
import com.mall4j.cloud.order.vo.OrderVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderPageVO;
import com.mall4j.cloud.order.vo.merchant.MerchantAddressVO;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderDetailVO;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderSummaryVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;


@RestController("multishopOrderController")
@RequestMapping("/m/order")
@Tag(name = "multishop-订单接口")
public class OrderController {
    private final OrderService orderService;
    private final OrderAddrService orderAddrService;
    private final MerchantOrderQueryService merchantOrderQueryService;
    private final OrderShippingService orderShippingService;

    public OrderController(OrderService orderService, OrderAddrService orderAddrService,
                           MerchantOrderQueryService merchantOrderQueryService,
                           OrderShippingService orderShippingService) {
        this.orderService = orderService;
        this.orderAddrService = orderAddrService;
        this.merchantOrderQueryService = merchantOrderQueryService;
        this.orderShippingService = orderShippingService;
    }

    @GetMapping("/page")
    @Operation(summary = "按当前商家店铺分页读取订单")
    public ServerResponseEntity<ConsumerOrderPageVO<MerchantOrderSummaryVO>> page(
            @ModelAttribute MerchantOrderQueryRequest query) {
        return ServerResponseEntity.success(merchantOrderQueryService.search(AuthUserContext.get(), query));
    }

    @GetMapping("/order_info/{orderId}")
    @Operation(summary = "读取本店当前订单详情")
    public ServerResponseEntity<MerchantOrderDetailVO> info(@PathVariable("orderId") String orderId) {
        return ServerResponseEntity.success(merchantOrderQueryService.detail(AuthUserContext.get(), orderId));
    }

    /** Legacy address read is now proven through a current order belonging to the token shop. */
    @GetMapping("/order_addr/{orderAddrId}")
    @Operation(summary = "读取本店订单收货地址快照")
    public ServerResponseEntity<MerchantAddressVO> getOrderAddr(@PathVariable("orderAddrId") String orderAddrId) {
        return ServerResponseEntity.success(merchantOrderQueryService.address(AuthUserContext.get(), orderAddrId));
    }

    /** Retained for the old merchant client; the parent order lookup remains tenant-scoped. */
    @GetMapping("/order_item_and_address/{orderId}")
    @Operation(summary = "订单项待发货数量查询")
    public ServerResponseEntity<OrderVO> getOrderItemAndAddress(@PathVariable("orderId") Long orderId) {
        UserInfoInTokenBO identity = AuthUserContext.get();
        merchantOrderQueryService.requireMerchantShop(identity);
        Order order = orderService.getOrderAndOrderItemData(orderId, identity.getTenantId());
        if (order == null) return ServerResponseEntity.success(null);
        OrderVO orderVO = com.mall4j.cloud.common.util.BeanUtil.map(order, OrderVO.class);
        OrderAddr orderAddr = orderAddrService.getByOrderAddrId(order.getOrderAddrId());
        orderVO.setOrderAddr(com.mall4j.cloud.common.util.BeanUtil.map(orderAddr, OrderAddrVO.class));
        return ServerResponseEntity.success(orderVO);
    }

    @PostMapping("/delivery")
    @Operation(summary = "按版本及幂等键为本店订单发货")
    public ServerResponseEntity<MerchantOrderDetailVO> delivery(
            @Valid @RequestBody ShipInput input,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return ServerResponseEntity.success(orderShippingService.ship(AuthUserContext.get(), input, idempotencyKey));
    }
}
