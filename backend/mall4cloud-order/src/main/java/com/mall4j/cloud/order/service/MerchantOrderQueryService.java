package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.util.BeanUtil;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderQueryCriteria;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderQueryRequest;
import com.mall4j.cloud.order.mapper.MerchantOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.model.LogisticsCarrier;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.model.OrderShipment;
import com.mall4j.cloud.order.vo.OrderItemVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderPageVO;
import com.mall4j.cloud.order.vo.merchant.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class MerchantOrderQueryService {
    @org.springframework.beans.factory.annotation.Autowired private ConsumerOrderSnapshotService snapshotService;
    private static final int DEFAULT_PAGE_NUM = 1;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final Set<Integer> STATUSES = Set.of(1, 2, 3, 5, 6);
    private static final Pattern POSITIVE_ID = Pattern.compile("^[1-9][0-9]{0,18}$");
    private static final Pattern NUMERIC_KEYWORD = Pattern.compile("^[0-9]{1,19}$");
    private static final Pattern RECIPIENT_PHONE = Pattern.compile("^[0-9]{1,20}$");

    private final MerchantOrderQueryMapper mapper;
    private final OrderShippingMapper shippingMapper;
    private final OrderTransactionProjectionService transactionProjectionService;

    public MerchantOrderQueryService(MerchantOrderQueryMapper mapper, OrderShippingMapper shippingMapper,
                                     OrderTransactionProjectionService transactionProjectionService) {
        this.mapper = mapper;
        this.shippingMapper = shippingMapper;
        this.transactionProjectionService = transactionProjectionService;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MerchantOrderSummaryVO summaryForWorkbench(long shop,long orderId){
        if (shop <= 0 || orderId <= 0) throw ApiV1Exception.rejected("NOT_FOUND");
        Order order = mapper.selectOrder(orderId, shop);
        if (order == null) throw ApiV1Exception.rejected("NOT_FOUND");
        List<OrderItem> items = mapper.selectItems(List.of(orderId), shop);
        // The workbench only needs the order summary. Leave contact details on the order screens.
        var summary = toSummary(order, items == null ? List.of() : items, null);
        transactionProjectionService.enrichMerchant(summary, order, order.getUserId(),
                shippingMapper.getShipment(orderId, shop) != null);
        return summary;
    }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ConsumerOrderPageVO<MerchantOrderSummaryVO> search(UserInfoInTokenBO identity,
                                                               MerchantOrderQueryRequest request) {
        long shopId = requireMerchantShop(identity);
        Query q = normalize(request);
        MerchantOrderQueryCriteria criteria = new MerchantOrderQueryCriteria(shopId, q.status(), q.orderId(),
                q.keywordOrderId(), q.keyword(), q.recipientName(), q.recipientPhone(), q.exactPhoneMatch(), q.startsAt(), q.endsAt(),
                (long) (q.pageNum() - 1) * q.pageSize(), q.pageSize());
        long total = mapper.countOrders(criteria);
        List<Order> orders = mapper.selectOrderPage(criteria);
        if (orders == null) orders = List.of();
        Map<Long, List<OrderItem>> items = loadItems(shopId, orders);
        Map<Long, OrderAddr> addresses = loadAddresses(shopId, orders);
        List<Long> orderIds = orders.stream().map(Order::getOrderId).filter(Objects::nonNull).distinct().toList();
        Set<Long> shippedOrderIds = orderIds.isEmpty() ? Set.of()
                : new HashSet<>(Optional.ofNullable(shippingMapper.listShipmentOrderIds(orderIds, shopId)).orElse(List.of()));
        List<MerchantOrderSummaryVO> rows = new ArrayList<>(orders.size());
        for (Order order : orders) {
            MerchantOrderSummaryVO row = toSummary(order, items.getOrDefault(order.getOrderId(), List.of()),
                    order.getOrderAddrId() == null ? null : addresses.get(order.getOrderAddrId()));
            transactionProjectionService.enrichMerchant(row, order, order.getUserId(),
                    shippedOrderIds.contains(order.getOrderId()));
            rows.add(row);
        }
        return new ConsumerOrderPageVO<>(rows, total,
                total == 0 ? 0 : (total / q.pageSize() + (total % q.pageSize() == 0 ? 0 : 1)),
                q.pageNum(), q.pageSize());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MerchantOrderDetailVO detail(UserInfoInTokenBO identity, String rawOrderId) {
        long shopId = requireMerchantShop(identity);
        long orderId = parseId("orderId", rawOrderId);
        Order order = mapper.selectOrder(orderId, shopId);
        if (order == null) {
            if (mapper.existsOrder(orderId)) throw ApiV1Exception.rejected("FORBIDDEN");
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
        List<OrderItem> itemRows = mapper.selectItems(List.of(orderId), shopId);
        MerchantOrderDetailVO detail = toDetail(order, itemRows == null ? List.of() : itemRows, shopId);
        transactionProjectionService.enrichMerchant(detail, order, order.getUserId(),
                detail.getLogistics() != null && detail.getLogistics().getTrackingNumber() != null);
        var evidence=new com.mall4j.cloud.order.vo.OrderShopVO();evidence.setOrderItems(detail.getOrderItems());snapshotService.enrich(evidence,order,order.getUserId());
        detail.setFees(evidence.getFees());detail.setAllocations(evidence.getAllocations());detail.setInvoice(evidence.getInvoice());detail.setRemarks(evidence.getRemarks());var reasons=new LinkedHashMap<>(evidence.getUnavailableReasons());if(detail.getOrderAddr()!=null)reasons.remove("orderAddr");if(detail.getLogistics()!=null && detail.getLogistics().getUnavailableReason()!=null)reasons.put("logisticsEvents",detail.getLogistics().getUnavailableReason());detail.setUnavailableReasons(reasons);
        return detail;
    }

    @Transactional(readOnly = true)
    public MerchantAddressVO address(UserInfoInTokenBO identity, String rawAddressId) {
        long shopId = requireMerchantShop(identity);
        long addressId = parseId("orderAddrId", rawAddressId);
        OrderAddr address = mapper.selectAddressForShop(addressId, shopId);
        if (address == null) {
            if (mapper.addressUsedByOtherShop(addressId, shopId)) throw ApiV1Exception.rejected("FORBIDDEN");
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
        return toAddress(address);
    }

    @Transactional(readOnly = true)
    public List<CarrierVO> carriers() {
        // ORD-010 is a public dictionary under /ua; it contains no order or tenant data.
        List<LogisticsCarrier> configured = shippingMapper.listEnabledCarriers();
        if (configured == null) return List.of();
        return configured.stream().filter(LogisticsCarrier::isEnabled)
                .map(c -> new CarrierVO(c.getCarrierCode(), c.getName(), c.getTrackingPattern(), true)).toList();
    }

    public long requireMerchantShop(UserInfoInTokenBO identity) {
        if (identity == null || identity.getUserId() == null || identity.getUserId() <= 0) {
            throw ApiV1Exception.rejected("A00004");
        }
        if (!Objects.equals(SysTypeEnum.MULTISHOP.value(), identity.getSysType())
                || identity.getTenantId() == null || identity.getTenantId() <= 0) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        return identity.getTenantId();
    }

    private MerchantOrderSummaryVO toSummary(Order order, List<OrderItem> items, OrderAddr address) {
        MerchantOrderSummaryVO row = new MerchantOrderSummaryVO();
        row.setOrderId(order.getOrderId()); row.setShopId(order.getShopId()); row.setShopName(order.getShopName());
        row.setRecipientName(address == null ? null : address.getConsignee());
        row.setRecipientPhone(address == null ? null : address.getMobile());
        row.setStatus(order.getStatus()); row.setTotal(order.getTotal()); row.setTotalNum(order.getAllCount());
        row.setCreateTime(order.getCreateTime()); row.setVersion(order.getVersion());
        row.setOrderItems(BeanUtil.mapAsList(items, OrderItemVO.class));
        row.setCancelRefundStatus(null);
        return row;
    }

    private MerchantOrderDetailVO toDetail(Order order, List<OrderItem> items, long shopId) {
        MerchantOrderDetailVO detail = new MerchantOrderDetailVO();
        OrderAddr address = order.getOrderAddrId() == null ? null : mapper.selectAddressForShop(order.getOrderAddrId(), shopId);
        MerchantOrderSummaryVO summary = toSummary(order, items, address);
        detail.setOrderId(summary.getOrderId()); detail.setShopId(summary.getShopId());
        detail.setShopName(summary.getShopName()); detail.setStatus(summary.getStatus());
        detail.setRecipientName(summary.getRecipientName()); detail.setRecipientPhone(summary.getRecipientPhone());
        detail.setTotal(summary.getTotal()); detail.setTotalNum(summary.getTotalNum());
        detail.setCreateTime(summary.getCreateTime()); detail.setVersion(summary.getVersion());
        detail.setOrderItems(summary.getOrderItems()); detail.setCancelRefundStatus(null);
        detail.setPayTime(order.getPayTime()); detail.setDeliveryTime(order.getDeliveryTime());
        detail.setFinallyTime(order.getFinallyTime()); detail.setCancelTime(order.getCancelTime());
        detail.setOrderAddr(address == null ? null : toAddress(address));
        OrderShipment shipment = shippingMapper.getShipment(order.getOrderId(), shopId);
        detail.setLogistics(MerchantShipmentTimelineService.build(shipment, order.getFinallyTime()));
        return detail;
    }

    private MerchantAddressVO toAddress(OrderAddr source) {
        MerchantAddressVO target = new MerchantAddressVO();
        target.setAddrId(source.getOrderAddrId()); target.setConsignee(source.getConsignee());
        target.setMobile(source.getMobile()); target.setProvinceId(source.getProvinceId());
        target.setCityId(source.getCityId()); target.setAreaId(source.getAreaId());
        target.setProvince(source.getProvince()); target.setCity(source.getCity()); target.setArea(source.getArea());
        target.setAddr(source.getAddr()); target.setPostCode(source.getPostCode());
        return target;
    }

    private Map<Long, List<OrderItem>> loadItems(long shopId, List<Order> orders) {
        if (orders.isEmpty()) return Map.of();
        List<Long> ids = orders.stream().map(Order::getOrderId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        List<OrderItem> rows = mapper.selectItems(ids, shopId);
        if (rows == null || rows.isEmpty()) return Map.of();
        return rows.stream().filter(item -> item.getOrderId() != null)
                .collect(Collectors.groupingBy(OrderItem::getOrderId, LinkedHashMap::new, Collectors.toList()));
    }

    private Map<Long, OrderAddr> loadAddresses(long shopId, List<Order> orders) {
        if (orders.isEmpty()) return Map.of();
        List<Long> ids = orders.stream().map(Order::getOrderAddrId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        List<OrderAddr> rows = mapper.selectAddressesForShop(ids, shopId);
        if (rows == null || rows.isEmpty()) return Map.of();
        return rows.stream().filter(address -> address.getOrderAddrId() != null)
                .collect(Collectors.toMap(OrderAddr::getOrderAddrId, address -> address, (left, right) -> left, LinkedHashMap::new));
    }

    private Query normalize(MerchantOrderQueryRequest request) {
        MerchantOrderQueryRequest input = request == null ? new MerchantOrderQueryRequest() : request;
        int pageNum = parseInt("pageNum", input.getPageNum(), DEFAULT_PAGE_NUM, 1, 500);
        int pageSize = parseInt("pageSize", input.getPageSize(), DEFAULT_PAGE_SIZE, 1, 100);
        Integer status = input.getStatus() == null || input.getStatus().isBlank() ? null
                : parseInt("status", input.getStatus(), 0, 0, Integer.MAX_VALUE);
        if (status != null && !STATUSES.contains(status)) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "status", "订单状态不在接口允许范围内");
        String keyword = trim(input.getKeyword());
        if (keyword != null && keyword.codePointCount(0, keyword.length()) > 100) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "keyword", "关键词最多 100 个字符");
        }
        Long orderId = input.getOrderId() == null || input.getOrderId().isBlank() ? null : parseId("orderId", input.getOrderId());
        Long keywordOrderId = null;
        if (keyword != null && NUMERIC_KEYWORD.matcher(keyword).matches()) {
            try { keywordOrderId = Long.parseLong(keyword); } catch (NumberFormatException ignored) { /* name search remains available */ }
        }
        String recipientPhone = trim(input.getRecipientPhone());
        if (recipientPhone != null && !RECIPIENT_PHONE.matcher(recipientPhone).matches()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "recipientPhone", "收件人手机号应为 1 至 20 位数字");
        }
        String recipientPhoneMatch = trim(input.getRecipientPhoneMatch());
        if (recipientPhoneMatch != null && !Set.of("EXACT", "CONTAINS").contains(recipientPhoneMatch)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "recipientPhoneMatch", "请选择精确匹配或包含匹配");
        }
        String recipientName = trim(input.getRecipientName());
        if (recipientName != null && recipientName.codePointCount(0, recipientName.length()) > 80) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "recipientName", "收件人姓名最多 80 个字符");
        }
        if (recipientName != null) recipientName = escapeLikeLiteral(recipientName);
        Date startsAt = parseInstant("startsAt", input.getStartsAt());
        Date endsAt = parseInstant("endsAt", input.getEndsAt());
        if (startsAt != null && endsAt != null && startsAt.after(endsAt)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "endsAt", "结束时间不能早于开始时间");
        }
        return new Query(pageNum, pageSize, status, orderId, keywordOrderId, keyword, recipientName, recipientPhone,
                "EXACT".equals(recipientPhoneMatch), startsAt, endsAt);
    }

    private String escapeLikeLiteral(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private int parseInt(String field, String raw, int defaultValue, int min, int max) {
        if (raw == null) return defaultValue;
        if (!raw.matches("[0-9]+")) throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "必须为整数");
        try {
            int value = Integer.parseInt(raw);
            if (value < min || value > max) throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "参数超出允许范围");
            return value;
        } catch (NumberFormatException ex) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "整数超出允许范围");
        }
    }

    private Date parseInstant(String field, String raw) {
        if (raw == null || raw.isBlank()) return null;
        if (raw.length() > 35) throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "时间格式或长度不符合要求");
        try { return Date.from(OffsetDateTime.parse(raw).toInstant()); }
        catch (DateTimeParseException ex) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "时间必须为带时区的 ISO8601 格式"); }
    }

    private long parseId(String field, String raw) {
        if (raw == null || !POSITIVE_ID.matcher(raw).matches()) throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "必须为正整数 Leaf ID 字符串");
        try { return Long.parseLong(raw); }
        catch (NumberFormatException ex) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "超出 Long 范围"); }
    }

    private String trim(String value) {
        if (value == null) return null;
        String v = value.trim();
        return v.isEmpty() ? null : v;
    }

    private record Query(int pageNum, int pageSize, Integer status, Long orderId, Long keywordOrderId,
                         String keyword, String recipientName, String recipientPhone, boolean exactPhoneMatch, Date startsAt, Date endsAt) { }
}
