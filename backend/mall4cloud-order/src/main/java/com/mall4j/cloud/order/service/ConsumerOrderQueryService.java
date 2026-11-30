package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.util.BeanUtil;
import com.mall4j.cloud.order.dto.app.ConsumerOrderQueryCriteria;
import com.mall4j.cloud.order.dto.app.ConsumerOrderQueryRequest;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.vo.OrderItemVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderPageVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderSummaryVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class ConsumerOrderQueryService {
    private static final int DEFAULT_PAGE_NUM = 1;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_NUM = 500;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_NAME_LENGTH = 100;
    private static final Set<Integer> CONTRACT_STATUSES = Set.of(1, 2, 3, 5, 6);
    private static final Pattern POSITIVE_LEAF_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern LEGACY_NUMERIC_KEYWORD = Pattern.compile("[0-9]{1,19}");

    private final ConsumerOrderQueryMapper mapper;
    private final OrderTransactionProjectionService transactionProjectionService;

    public ConsumerOrderQueryService(ConsumerOrderQueryMapper mapper,
                                     OrderTransactionProjectionService transactionProjectionService) {
        this.mapper = mapper;
        this.transactionProjectionService = transactionProjectionService;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ConsumerOrderPageVO<ConsumerOrderSummaryVO> search(UserInfoInTokenBO identity,
                                                               ConsumerOrderQueryRequest request) {
        long userId = requireConsumerUserId(identity);
        NormalizedQuery query = normalize(request);
        long offset = (long) (query.pageNum() - 1) * query.pageSize();
        ConsumerOrderQueryCriteria criteria = new ConsumerOrderQueryCriteria(userId, query.status(),
                query.orderId(), query.spuName(), offset, query.pageSize());

        long total = mapper.countOwnedOrders(criteria);
        List<Order> orders = mapper.selectOwnedOrderPage(criteria);
        if (orders == null) orders = List.of();
        Map<Long, List<OrderItem>> itemsByOrderId = loadItems(userId, orders);
        List<ConsumerOrderSummaryVO> summaries = new ArrayList<>(orders.size());
        for (Order order : orders) {
            ConsumerOrderSummaryVO summary = toSummary(order, itemsByOrderId.getOrDefault(order.getOrderId(), List.of()));
            transactionProjectionService.enrich(summary, order, userId);
            summaries.add(summary);
        }
        long pages = total / query.pageSize() + (total % query.pageSize() == 0 ? 0 : 1);
        return new ConsumerOrderPageVO<>(summaries, total, pages, query.pageNum(), query.pageSize());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Order getOwnedOrder(UserInfoInTokenBO identity, String rawOrderId) {
        long userId = requireConsumerUserId(identity);
        long orderId = parseOrderId(rawOrderId);
        Order order = mapper.selectOwnedOrder(orderId, userId);
        if (order == null) throw ApiV1Exception.rejected("NOT_FOUND");
        return order;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<OrderItem> getOwnedOrderItems(UserInfoInTokenBO identity, Order order) {
        long userId = requireConsumerUserId(identity);
        if (order == null || order.getOrderId() == null || !Long.valueOf(userId).equals(order.getUserId())
                || !Integer.valueOf(0).equals(order.getDeleteStatus())) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
        List<OrderItem> items = mapper.selectOwnedOrderItems(List.of(order.getOrderId()), userId);
        return items == null ? List.of() : items;
    }

    public long requireConsumerUserId(UserInfoInTokenBO identity) {
        if (identity == null || identity.getUserId() == null || identity.getUserId() <= 0
                || identity.getSysType() == null) {
            throw ApiV1Exception.rejected("A00004");
        }
        if (!SysTypeEnum.ORDINARY.value().equals(identity.getSysType())) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        return identity.getUserId();
    }

    private Map<Long, List<OrderItem>> loadItems(long userId, List<Order> orders) {
        if (orders.isEmpty()) return Map.of();
        List<Long> orderIds = orders.stream().map(Order::getOrderId).filter(id -> id != null).distinct().toList();
        if (orderIds.isEmpty()) return Map.of();
        List<OrderItem> rows = mapper.selectOwnedOrderItems(orderIds, userId);
        if (rows == null || rows.isEmpty()) return Map.of();
        return rows.stream().filter(item -> item.getOrderId() != null)
                .collect(Collectors.groupingBy(OrderItem::getOrderId, HashMap::new, Collectors.toList()));
    }

    private ConsumerOrderSummaryVO toSummary(Order order, List<OrderItem> items) {
        ConsumerOrderSummaryVO summary = new ConsumerOrderSummaryVO();
        summary.setOrderId(order.getOrderId());
        summary.setShopId(order.getShopId());
        summary.setShopName(order.getShopName());
        summary.setStatus(order.getStatus());
        summary.setIsPayed(order.getIsPayed());
        summary.setTotal(order.getTotal());
        summary.setTotalNum(order.getAllCount());
        summary.setAllCount(order.getAllCount());
        summary.setCreateTime(order.getCreateTime());
        summary.setPayTime(order.getPayTime());
        summary.setDeliveryTime(order.getDeliveryTime());
        summary.setFinallyTime(order.getFinallyTime());
        summary.setCancelTime(order.getCancelTime());
        summary.setUpdateTime(order.getUpdateTime());
        summary.setDeliveryType(order.getDeliveryType());
        summary.setCloseType(order.getCloseType());
        summary.setOrderItems(BeanUtil.mapAsList(items, OrderItemVO.class));
        summary.setVersion(order.getVersion() == null ? 1L : order.getVersion());
        return summary;
    }

    private NormalizedQuery normalize(ConsumerOrderQueryRequest request) {
        ConsumerOrderQueryRequest input = request == null ? new ConsumerOrderQueryRequest() : request;
        int pageNum = parseInteger("pageNum", input.getPageNum(), DEFAULT_PAGE_NUM, 1, MAX_PAGE_NUM);
        int pageSize = parseInteger("pageSize", input.getPageSize(), DEFAULT_PAGE_SIZE, 1, MAX_PAGE_SIZE);
        Integer status = input.getStatus() == null ? null : parseInteger("status", input.getStatus(), 0, 0, Integer.MAX_VALUE);
        if (status != null && !CONTRACT_STATUSES.contains(status)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "status", "订单状态不在接口允许范围内");
        }

        String explicitName = trimToNull(input.getSpuName());
        String keyword = trimToNull(input.getKeyword());
        validateNameLength("spuName", explicitName);
        validateNameLength("keyword", keyword);
        Long orderId = null;
        String spuName = explicitName;
        if (spuName == null && keyword != null) {
            if (LEGACY_NUMERIC_KEYWORD.matcher(keyword).matches()) {
                try {
                    orderId = Long.parseLong(keyword);
                } catch (NumberFormatException ignored) {
                    // Preserve legacy keyword behavior: an oversized digit string is searched as a name.
                    spuName = keyword;
                }
            } else {
                spuName = keyword;
            }
        }
        return new NormalizedQuery(pageNum, pageSize, status, orderId, spuName);
    }

    private long parseOrderId(String value) {
        if (value == null || !POSITIVE_LEAF_ID.matcher(value).matches()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderId", "订单号必须为正整数十进制字符串");
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderId", "订单号超出 Long 范围");
        }
    }

    private int parseInteger(String field, String rawValue, int defaultValue, int minimum, int maximum) {
        if (rawValue == null) return defaultValue;
        String value = rawValue.trim();
        if (!value.matches("[0-9]+")) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "必须为整数");
        }
        final int parsed;
        try {
            parsed = Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "整数超出允许范围");
        }
        if (parsed < minimum || parsed > maximum) {
            String range = "pageNum".equals(field) ? "页码范围为 1 至 500"
                    : "pageSize".equals(field) ? "每页数量范围为 1 至 100" : "订单状态不在接口允许范围内";
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, range);
        }
        return parsed;
    }

    private void validateNameLength(String field, String value) {
        if (value != null && value.codePointCount(0, value.length()) > MAX_NAME_LENGTH) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "商品名关键字最多 100 个字符");
        }
    }

    private String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record NormalizedQuery(int pageNum, int pageSize, Integer status, Long orderId, String spuName) { }
}
