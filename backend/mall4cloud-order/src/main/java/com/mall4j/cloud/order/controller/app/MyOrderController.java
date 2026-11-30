package com.mall4j.cloud.order.controller.app;

import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.order.dto.app.ConsumerOrderQueryRequest;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.service.*;
import com.mall4j.cloud.order.service.OrderAddrService;
import com.mall4j.cloud.order.service.OrderItemService;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.order.service.OrderTransactionProjectionService;
import com.mall4j.cloud.order.service.ConsumerOrderQueryService;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.service.checkout.CheckoutRequestValidation;
import com.mall4j.cloud.order.service.checkout.CheckoutPublicErrorCode;
import com.mall4j.cloud.order.service.checkout.CheckoutReplacementService;
import com.mall4j.cloud.order.service.checkout.CheckoutOrderActionService;
import com.mall4j.cloud.order.dto.app.CancelOrderRequest;
import com.mall4j.cloud.order.vo.app.CancelOrderResultVO;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import com.mall4j.cloud.order.vo.OrderAddrVO;
import com.mall4j.cloud.order.vo.OrderCountVO;
import com.mall4j.cloud.order.vo.OrderItemVO;
import com.mall4j.cloud.order.vo.OrderShopVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderPageVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderSummaryVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;

/**
 * 我的订单
 *
 * @author FrozenWatermelon
 */
@RestController
@RequestMapping("/p/myOrder")
@Tag(name = "app-我的订单接口")
public class MyOrderController {

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderItemService orderItemService;
    @Autowired
    private OrderAddrService orderAddrService;

    @Autowired
    private ConsumerOrderQueryService consumerOrderQueryService;

    @Autowired
    private CheckoutReplacementService checkoutReplacementService;
    @Autowired
    private CheckoutOrderActionService orderActionService;
    @Autowired
    private OrderTransactionProjectionService transactionProjectionService;


    /**
     * 订单详情信息接口
     */
    @GetMapping("/order_detail")
    @Operation(summary = "订单详情信息" , description = "根据订单号获取订单详情信息")
    @Parameter(name = "orderId", description = "订单号" , required = true)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ServerResponseEntity<OrderShopVO> orderDetail(@RequestParam(value = "orderId") String orderId) {
        Long userId = consumerUserId();
        Order order = consumerOrderQueryService.getOwnedOrder(AuthUserContext.get(), orderId);
        OrderShopVO orderShopDto = new OrderShopVO();
        OrderAddr orderAddr = orderAddrService.getByOrderAddrId(order.getOrderAddrId());
        List<OrderItem> orderItems = consumerOrderQueryService.getOwnedOrderItems(AuthUserContext.get(), order);
        orderShopDto.setShopId(order.getShopId());
        orderShopDto.setDeliveryType(order.getDeliveryType());
        orderShopDto.setShopName(order.getShopName());
        orderShopDto.setCreateTime(order.getCreateTime());
        orderShopDto.setStatus(order.getStatus());
        orderShopDto.setIsPayed(order.getIsPayed());
        orderShopDto.setOrderAddr(BeanUtil.map(orderAddr, OrderAddrVO.class));
        // 付款时间
        orderShopDto.setPayTime(order.getPayTime());
        // 发货时间
        orderShopDto.setDeliveryTime(order.getDeliveryTime());
        // 完成时间
        orderShopDto.setFinallyTime(order.getFinallyTime());
        // 取消时间
        orderShopDto.setCancelTime(order.getCancelTime());
        // 更新时间
        orderShopDto.setUpdateTime(order.getUpdateTime());
        orderShopDto.setOrderItems(BeanUtil.mapAsList(orderItems, OrderItemVO.class));
        orderShopDto.setTotal(order.getTotal());
        orderShopDto.setTotalNum(order.getAllCount());
        transactionProjectionService.enrich(orderShopDto, order, userId);

        return ServerResponseEntity.success(orderShopDto);
    }

    @GetMapping("/order_count")
    @Operation(summary = "计算各个订单数量" , description = "根据订单状态计算各个订单数量")
    public ServerResponseEntity<OrderCountVO> orderCount() {
        Long userId = consumerUserId();
        OrderCountVO orderCount = orderService.countNumberOfStatus(userId);
        return ServerResponseEntity.success(orderCount);
    }

    /**
     * 分页获取
     */
    @GetMapping("/search_order")
    @Operation(summary = "订单列表信息查询" , description = "根据订单编号或者订单中商品名称搜索")
    public ServerResponseEntity<ConsumerOrderPageVO<ConsumerOrderSummaryVO>> searchOrder(
            @ModelAttribute ConsumerOrderQueryRequest query) {
        return ServerResponseEntity.success(consumerOrderQueryService.search(AuthUserContext.get(), query));
    }

    /**
     * 取消订单
     */
    @PutMapping("/cancel/{orderId}")
    @Operation(summary = "根据订单号取消订单" , description = "根据订单号取消订单")
    @Parameter(name = "orderId", description = "订单号" , required = true)
    public ServerResponseEntity<CancelOrderResultVO> cancel(@PathVariable("orderId") Long orderId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) CancelOrderRequest request) {
        if (request != null) CheckoutRequestValidation.rejectUnknownFields(request);
        Long userId = consumerUserId();
        Order order = orderService.getOrderByOrderIdAndUserId(orderId, userId);
        if (!Objects.equals(order.getStatus(), OrderStatus.UNPAY.value())) {
            if (idempotencyKey == null || idempotencyKey.isBlank()) return ServerResponseEntity.fail(ResponseEnum.ORDER_PAYED);
        }
        return ServerResponseEntity.success(orderActionService.cancel(userId, orderId, idempotencyKey, request));
    }

    @ExceptionHandler(CheckoutException.class)
    public ServerResponseEntity<?> checkoutError(CheckoutException ex) {
        String code = CheckoutPublicErrorCode.normalize(ex.getReason());
        ServerResponseEntity<Object> response = new ServerResponseEntity<>();
        response.setCode(code);
        response.setMsg(ex.getMessage());
        CheckoutErrorData source = ex.getData();
        var fieldErrors = CheckoutPublicErrorCode.fieldErrors(source);
        response.setData(fieldErrors.isEmpty() ? new CheckoutErrorData(code, source.skuId(), source.requestedCount(),
                source.availableStock(), source.latestQuote(), source.details()) : fieldErrors);
        return response;
    }


    /**
     * 确认收货
     */
    @PutMapping("/receipt/{orderId}")
    @Operation(summary = "根据订单号确认收货" , description = "根据订单号确认收货")
    public ServerResponseEntity<String> receipt(@PathVariable("orderId") Long orderId) {
        Long userId = consumerUserId();
        Order order = orderService.getOrderByOrderIdAndUserId(orderId, userId);
        if (!Objects.equals(order.getStatus(), OrderStatus.CONSIGNMENT.value())) {
            // 订单未发货，无法确认收货
            return ServerResponseEntity.fail(ResponseEnum.ORDER_NO_DELIVERY);
        }
        List<OrderItem> orderItems = orderItemService.listOrderItemsByOrderId(orderId);
        order.setOrderItems(orderItems);
        // 确认收货
        orderService.receiptOrder(order.getOrderId());
        return ServerResponseEntity.success();
    }

    /**
     * 删除订单
     */
    @DeleteMapping("/{orderId}")
    @Operation(summary = "根据订单号删除订单" , description = "根据订单号删除订单")
    @Parameter(name = "orderId", description = "订单号" , required = true)
    public ServerResponseEntity<String> delete(@PathVariable("orderId") Long orderId) {
        Long userId = consumerUserId();
        Order order = orderService.getOrderByOrderIdAndUserId(orderId, userId);
        if (!Objects.equals(order.getStatus(), OrderStatus.SUCCESS.value()) && !Objects.equals(order.getStatus(), OrderStatus.CLOSE.value()) ) {
            // 订单未完成或未关闭，无法删除订单
            return ServerResponseEntity.fail(ResponseEnum.ORDER_NOT_FINISH_OR_CLOSE);
        }
        // 删除订单
        orderService.deleteOrder(order.getOrderId());
        return ServerResponseEntity.success();
    }

    private Long consumerUserId() {
        return consumerOrderQueryService.requireConsumerUserId(AuthUserContext.get());
    }
}
