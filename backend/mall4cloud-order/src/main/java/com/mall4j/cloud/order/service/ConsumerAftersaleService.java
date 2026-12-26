package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.dto.FileReferenceAccessRequest;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopReturnAddressVO;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.order.dto.app.AftersaleApplyRequest;
import com.mall4j.cloud.order.dto.app.ReasonInput;
import com.mall4j.cloud.order.dto.app.ReturnSubmitRequest;
import com.mall4j.cloud.order.dto.app.StrictCheckoutRequest;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderItemRefundTotal;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.model.AftersaleEntity;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import com.mall4j.cloud.order.model.AftersaleFileEntity;
import com.mall4j.cloud.order.model.AftersaleItemEntity;
import com.mall4j.cloud.order.model.AftersaleReturnEntity;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.model.OrderItemSettlementSnapshot;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.vo.app.AftersaleEligibilityVO;
import com.mall4j.cloud.order.vo.app.AftersalePageVO;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import io.seata.core.context.RootContext;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class ConsumerAftersaleService {
    @Autowired private MarketingRefundOutboxService marketingRefundOutbox;
    @org.springframework.beans.factory.annotation.Autowired private ConsumerMessageOutbox consumerMessages;
    @org.springframework.beans.factory.annotation.Value("${morrow.pickup.test-enabled:false}") private boolean testPickupEnabled;
    private static final String APPLY_PATH = "/mall4cloud_order/a/aftersales";
    private static final Set<String> APPLY_TYPES = Set.of("REFUND_ONLY", "RETURN_REFUND");
    private static final Set<String> REASONS = Set.of("QUALITY", "NOT_AS_DESCRIBED", "WRONG_ITEM", "NOT_RECEIVED",
            "CHANGE_MIND", "SIZE", "OTHER");
    private static final Set<String> SEVEN_DAY_REASONS = Set.of("CHANGE_MIND", "SIZE");
    private static final Set<String> LIST_STATUSES = Set.of("PENDING_REVIEW", "WAIT_RETURN", "RETURNING",
            "WAIT_INSPECTION", "REFUNDING", "COMPLETED", "REJECTED", "PLATFORM_PENDING", "CLOSED");
    private static final Pattern LEAF_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9_-]{16,128}");
    private static final long MAX_FEE = 1_000_000_000_000L;
    private static final String APPLICATION_STATUS = "PENDING_REVIEW";

    private final ConsumerOrderQueryService consumerOrderQueryService;
    private final ConsumerOrderQueryMapper orderQueryMapper;
    private final AftersaleMapper aftersaleMapper;
    private final CheckoutMapper checkoutMapper;
    private final SegmentFeignClient segmentFeignClient;
    private final FileReferenceFeignClient fileReferenceFeignClient;
    private final OrderShippingMapper orderShippingMapper;
    private final ShopDetailFeignClient shopDetailFeignClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public ConsumerAftersaleService(ConsumerOrderQueryService consumerOrderQueryService,
                                    ConsumerOrderQueryMapper orderQueryMapper, AftersaleMapper aftersaleMapper,
                                    CheckoutMapper checkoutMapper, SegmentFeignClient segmentFeignClient,
                                    FileReferenceFeignClient fileReferenceFeignClient,
                                    OrderShippingMapper orderShippingMapper, ShopDetailFeignClient shopDetailFeignClient,
                                    ObjectMapper objectMapper) {
        this.consumerOrderQueryService = consumerOrderQueryService;
        this.orderQueryMapper = orderQueryMapper;
        this.aftersaleMapper = aftersaleMapper;
        this.checkoutMapper = checkoutMapper;
        this.segmentFeignClient = segmentFeignClient;
        this.fileReferenceFeignClient = fileReferenceFeignClient;
        this.orderShippingMapper = orderShippingMapper;
        this.shopDetailFeignClient = shopDetailFeignClient;
        this.objectMapper = objectMapper;
    }

    public ConsumerAftersaleService(ConsumerOrderQueryService consumerOrderQueryService,
                                    ConsumerOrderQueryMapper orderQueryMapper, AftersaleMapper aftersaleMapper,
                                    CheckoutMapper checkoutMapper, SegmentFeignClient segmentFeignClient,
                                    FileReferenceFeignClient fileReferenceFeignClient, ObjectMapper objectMapper) {
        this(consumerOrderQueryService, orderQueryMapper, aftersaleMapper, checkoutMapper, segmentFeignClient,
                fileReferenceFeignClient, null, null, objectMapper);
    }

    @GlobalTransactional(name = "morrow-consumer-aftersale-apply", rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public AftersaleVO apply(UserInfoInTokenBO identity, AftersaleApplyRequest request, String idempotencyKey) {
        long userId = consumerOrderQueryService.requireConsumerUserId(identity);
        if (!IDEMPOTENCY_KEY.matcher(idempotencyKey == null ? "" : idempotencyKey).matches()) {
            throw field("Idempotency-Key", "幂等键长度须为16至128，且仅含字母、数字、下划线或连字符");
        }
        if (request == null) throw field("body", "售后申请不能为空");
        rejectUnknownFields(request);
        String requestDigest = digest(json(request));
        CheckoutOrderOperation operation = beginOperation(userId, APPLY_PATH, idempotencyKey, requestDigest);
        if ("COMPLETED".equals(operation.getStatus())) return restoreWithFreshEvidence(operation.getResultJson(), userId);

        long orderId = parseLeafId(request.getOrderId(), "orderId");
        aftersaleMapper.insertFulfillmentGuard(orderId);
        if (!Objects.equals(aftersaleMapper.lockFulfillmentGuard(orderId), orderId)) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        Order order = orderQueryMapper.selectOwnedOrderForUpdate(orderId, userId);
        if (order == null) throw ApiV1Exception.rejected("NOT_FOUND");
        validateApplication(request, order);
        if ("RETURN_REFUND".equals(request.getType())) requireReturnReady(order);
        if (request.getVersion().longValue() != (order.getVersion() == null ? 1L : order.getVersion())) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        List<OrderItem> orderItems = orderQueryMapper.selectOwnedOrderItems(List.of(orderId), userId);
        FinancialState financial = financialState(order, userId, orderItems);
        List<AftersaleItemEntity> lines = requestedItems(request, order, userId, financial);
        Instant applicationTime = Instant.now();
        boolean sevenDayAutoApproved = shouldAutoApproveSevenDayReturn(request, order, financial, lines, applicationTime);
        AftersaleVO.ReturnAddress returnAddress = sevenDayAutoApproved ? loadReturnAddressSnapshot(order.getShopId()) : null;

        ServerResponseEntity<Long> idResult = segmentFeignClient.getSegmentId("mall4cloud-order-aftersale");
        if (idResult == null || !idResult.isSuccess() || idResult.getData() == null || idResult.getData() <= 0) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        long aftersaleId = idResult.getData();
        lines.forEach(line -> line.setAftersaleId(aftersaleId));
        String fileReferenceId = request.getEvidenceFileIds().isEmpty() ? null : fileReferenceId(userId, idempotencyKey);
        List<AftersaleFileEntity> evidenceFiles = claimEvidence(userId, request.getEvidenceFileIds(), fileReferenceId);
        releaseEvidenceOnRollback(userId, request.getEvidenceFileIds(), fileReferenceId);
        evidenceFiles.forEach(file -> file.setAftersaleId(aftersaleId));
        long goodsFee = lines.stream().mapToLong(AftersaleItemEntity::getRefundGoodsFee).reduce(0L, Math::addExact);
        AftersaleEntity application = new AftersaleEntity();
        application.setAftersaleId(aftersaleId); application.setOrderId(orderId); application.setUserId(userId);
        application.setShopId(order.getShopId()); application.setStatus(sevenDayAutoApproved ? "WAIT_RETURN" : APPLICATION_STATUS); application.setType(request.getType());
        application.setReasonCode(request.getReasonCode()); application.setDescription(request.getDescription());
        application.setRefundGoodsFee(goodsFee); application.setRefundFreightFee(0L); application.setVersion(1);
        application.setReviewDeadline(Date.from(applicationTime.plus(48, ChronoUnit.HOURS)));
        application.setFileReferenceId(fileReferenceId);
        try {
            if (aftersaleMapper.insertApplication(application) != 1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if (sevenDayAutoApproved && aftersaleMapper.insertReturnSnapshot(aftersaleId, objectMapper.writeValueAsString(returnAddress)) != 1)
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if (aftersaleMapper.insertItems(lines) != lines.size()
                    || aftersaleMapper.insertReservations(lines) != lines.size()
                    || (!evidenceFiles.isEmpty() && aftersaleMapper.insertFiles(evidenceFiles) != evidenceFiles.size())) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            AftersaleEventEntity event = new AftersaleEventEntity();
            event.setAftersaleId(aftersaleId);
            event.setCode(sevenDayAutoApproved ? "SEVEN_DAY_RETURN_AUTO_APPROVED" : "APPLICATION_SUBMITTED");
            event.setTitle(sevenDayAutoApproved ? "七天无理由退货已自动同意" : "已提交售后申请");
            event.setContent(sevenDayAutoApproved
                    ? "成交时商品与店铺均支持七天无理由，确认收货后168小时内申请；退货地址已保存，寄回验货后再退款"
                    : "申请已记录，退款金额和数量已预留，等待商家处理");
            event.setActorType(sevenDayAutoApproved ? "SYSTEM" : "CONSUMER");
            if (aftersaleMapper.insertEvent(event) != 1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            consumerMessages.aftersale(event.getEventId());

            AftersaleVO result = ownedProjection(aftersaleId, userId);
            completeOperation(userId, APPLY_PATH, idempotencyKey, result);
            return result;
        } catch (IOException ex) {
            releaseEvidence(userId, request.getEvidenceFileIds(), fileReferenceId);
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        } catch (RuntimeException ex) {
            releaseEvidence(userId, request.getEvidenceFileIds(), fileReferenceId);
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public AftersalePageVO page(UserInfoInTokenBO identity, Integer pageNum, Integer pageSize, String status) {
        long userId = consumerOrderQueryService.requireConsumerUserId(identity);
        int currentPage = pageNum == null ? 1 : pageNum;
        int currentSize = pageSize == null ? 20 : pageSize;
        if (currentPage < 1 || currentPage > 500) throw field("pageNum", "页码范围为1至500");
        if (currentSize < 1 || currentSize > 100) throw field("pageSize", "每页数量范围为1至100");
        if (status != null && !LIST_STATUSES.contains(status)) throw field("status", "售后状态不在接口允许范围内");
        long total = aftersaleMapper.countOwned(userId, status);
        long offset = (long) (currentPage - 1) * currentSize;
        List<AftersaleEntity> rows = aftersaleMapper.pageOwned(userId, status, offset, currentSize);
        List<Long> ids = rows == null ? List.of() : rows.stream().map(AftersaleEntity::getAftersaleId).toList();
        Map<Long, List<AftersaleItemEntity>> items = itemsById(ids, userId);
        Map<Long, List<AftersaleFileEntity>> files = filesById(ids, userId);
        Map<Long, List<AftersaleEventEntity>> events = eventsById(ids);
        List<AftersaleVO> resultRows = rows == null ? List.of() : rows.stream()
                .map(row -> toVO(row, items.getOrDefault(row.getAftersaleId(), List.of()),
                        files.getOrDefault(row.getAftersaleId(), List.of()), events.getOrDefault(row.getAftersaleId(), List.of())))
                .toList();
        AftersalePageVO result = new AftersalePageVO();
        result.setList(resultRows); result.setTotal(total);
        result.setPages(total == 0 ? 0 : (total + currentSize - 1) / currentSize);
        result.setPageNum(currentPage); result.setPageSize(currentSize);
        return result;
    }

    @Transactional(readOnly = true)
    public AftersaleVO detail(UserInfoInTokenBO identity, String rawAftersaleId) {
        long userId = consumerOrderQueryService.requireConsumerUserId(identity);
        long aftersaleId = parseLeafId(rawAftersaleId, "aftersaleId");
        return ownedProjection(aftersaleId, userId);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public AftersaleVO submitReturn(UserInfoInTokenBO identity, String rawAftersaleId,
                                    ReturnSubmitRequest request, String idempotencyKey) {
        long userId = consumerOrderQueryService.requireConsumerUserId(identity);
        long aftersaleId = parseLeafId(rawAftersaleId, "aftersaleId");
        if (!IDEMPOTENCY_KEY.matcher(idempotencyKey == null ? "" : idempotencyKey).matches())
            throw field("Idempotency-Key", "幂等键长度须为16至128，且仅含字母、数字、下划线或连字符");
        if (request == null) throw field("body", "寄回信息不能为空");
        rejectUnknownFields(request);
        if (request.getVersion() == null || request.getVersion() < 1
                || request.getCarrierCode() == null || request.getCarrierCode().isBlank() || request.getCarrierCode().length() > 32
                || request.getTrackingNumber() == null || request.getTrackingNumber().length() < 8 || request.getTrackingNumber().length() > 80)
            throw field("body", "必须提供有效承运商、运单号和 version");
        String path = "/mall4cloud_order/a/aftersales/" + aftersaleId + "/return";
        String hash = digest(request.getVersion() + "\n" + request.getCarrierCode() + "\n" + request.getTrackingNumber());
        CheckoutOrderOperation operation = beginOperation(userId, path, idempotencyKey, hash);
        if ("COMPLETED".equals(operation.getStatus())) return restoreWithFreshEvidence(operation.getResultJson(), userId);
        AftersaleEntity application = aftersaleMapper.lockOwned(aftersaleId, userId);
        if (application == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (!Objects.equals(application.getVersion(), request.getVersion())) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if (!"RETURN_REFUND".equals(application.getType()) || !"WAIT_RETURN".equals(application.getStatus()))
            throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        AftersaleReturnEntity returnInfo = aftersaleMapper.getReturnInfo(aftersaleId);
        if (returnInfo == null || returnInfo.getReturnAddressJson() == null || returnInfo.getSubmittedAt() != null)
            throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        var carrier = orderShippingMapper.getCarrier(request.getCarrierCode());
        if (carrier == null || !carrier.isEnabled() || carrier.getMode() == null
                || !("TEST".equals(carrier.getMode()) || "LIVE".equals(carrier.getMode())))
            throw field("carrierCode", "承运商未配置或不可用");
        Pattern trackingPattern;
        try { trackingPattern = Pattern.compile(carrier.getTrackingPattern()); }
        catch (RuntimeException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (!trackingPattern.matcher(request.getTrackingNumber()).matches())
            throw ApiV1Exception.fieldError("TRACKING_INVALID", "trackingNumber", "运单号不符合该承运商规则");
        if (aftersaleMapper.submitReturn(aftersaleId, application.getShopId(), request.getVersion(),
                request.getCarrierCode(), request.getTrackingNumber(), carrier.getMode()) != 1
                || aftersaleMapper.changeStatus(aftersaleId, application.getShopId(), request.getVersion(),
                "WAIT_RETURN", "RETURNING", null, null, null) != 1)
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        AftersaleEventEntity event = new AftersaleEventEntity();
        event.setAftersaleId(aftersaleId); event.setCode("RETURN_SHIPMENT_SUBMITTED"); event.setTitle("已提交寄回运单");
        event.setContent(request.getCarrierCode() + " / " + request.getTrackingNumber()); event.setActorType("CONSUMER");
        if (aftersaleMapper.insertEvent(event) != 1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        consumerMessages.aftersale(event.getEventId());
        AftersaleVO result = ownedProjection(aftersaleId, userId);
        completeOperation(userId, path, idempotencyKey, result);
        return result;
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public AftersaleVO cancel(UserInfoInTokenBO identity, String rawAftersaleId, String idempotencyKey,
                              ReasonInput request) {
        long userId = consumerOrderQueryService.requireConsumerUserId(identity);
        long aftersaleId = parseLeafId(rawAftersaleId, "aftersaleId");
        if (!IDEMPOTENCY_KEY.matcher(idempotencyKey == null ? "" : idempotencyKey).matches()) {
            throw field("Idempotency-Key", "幂等键长度须为16至128，且仅含字母、数字、下划线或连字符");
        }
        if (request == null || request.getVersion() == null || request.getVersion() < 1
                || request.getReason() == null || request.getReason().isBlank()
                || request.getReason().codePointCount(0, request.getReason().length()) > 500
                || request.getReason().chars().anyMatch(Character::isISOControl)) {
            throw field("body", "撤销申请必须提供有效 version 和 1 至 500 字符 reason");
        }
        rejectUnknownFields(request);
        String path = "/mall4cloud_order/a/aftersales/" + aftersaleId + "/cancel";
        String digest = digest("POST\n" + path + "\n" + request.getVersion() + "\n" + request.getReason());
        CheckoutOrderOperation operation = beginOperation(userId, path, idempotencyKey, digest);
        if ("COMPLETED".equals(operation.getStatus())) return restoreWithFreshEvidence(operation.getResultJson(), userId);

        AftersaleEntity application = aftersaleMapper.lockOwned(aftersaleId, userId);
        if (application == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (!Objects.equals(application.getVersion(), request.getVersion())) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if (!"PENDING_REVIEW".equals(application.getStatus()) || aftersaleMapper.hasUnresolvedRefund(aftersaleId)) {
            throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        }
        if (aftersaleMapper.closePending(aftersaleId, userId, request.getVersion()) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        int reservedBefore = aftersaleMapper.countReserved(aftersaleId, userId);
        int released = aftersaleMapper.releaseReservations(aftersaleId, userId);
        if (released != reservedBefore || aftersaleMapper.countReserved(aftersaleId, userId) != 0) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        AftersaleEventEntity event = new AftersaleEventEntity();
        event.setAftersaleId(aftersaleId); event.setCode("APPLICATION_CANCELLED"); event.setTitle("已撤销售后申请");
        event.setContent(request.getReason()); event.setActorType("CONSUMER");
        if (aftersaleMapper.insertEvent(event) != 1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        consumerMessages.aftersale(event.getEventId());
        AftersaleVO result = ownedProjection(aftersaleId, userId);
        completeOperation(userId, path, idempotencyKey, result);
        return result;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AftersaleEligibilityVO eligibility(UserInfoInTokenBO identity, String rawOrderId) {
        long userId = consumerOrderQueryService.requireConsumerUserId(identity);
        long orderId = parseLeafId(rawOrderId, "orderId");
        Order order = orderQueryMapper.selectOwnedOrder(orderId, userId);
        if (order == null) throw ApiV1Exception.rejected("NOT_FOUND");
        List<OrderItem> orderItems = orderQueryMapper.selectOwnedOrderItems(List.of(orderId), userId);
        Instant now = Instant.now();
        Instant deadline = order.getFinallyTime() == null ? null : order.getFinallyTime().toInstant().plus(7, ChronoUnit.DAYS);
        if (orderItems == null || orderItems.isEmpty()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (Integer.valueOf(1).equals(order.getStatus()) || Integer.valueOf(6).equals(order.getStatus())) {
            return unavailableEligibility(order,orderItems,now,deadline,true);
        }
        FinancialState financial;
        try { financial = financialState(order, userId, orderItems); }
        catch (ApiV1Exception unavailable) {
            if (!"AFTERSALE_INELIGIBLE".equals(unavailable.getCode())) throw unavailable;
            // Readable eligibility remains available even when its financial facts are unknown.
            // Submission still executes financialState and rejects unverified money.
            return unavailableEligibility(order,orderItems,now,deadline,false);
        }
        List<AftersaleEligibilityVO.Item> items = new ArrayList<>();
        boolean returnAvailable = returnReady(order);
        for (OrderItem item : orderItems) {
            LineFinancial line = financial.lines().get(item.getOrderItemId());
            if (line == null) throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
            long remainingFee = line.paidFee() - line.refundedFee() - line.reservedFee();
            int remainingQuantity = item.getCount() - line.refundedQuantity() - line.reservedQuantity();
            boolean available = (remainingFee > 0 || line.paidFee()==0) && remainingQuantity > 0 && eligibleOrderStatus(order.getStatus());
            String unavailable = available ? null : remainingQuantity <= 0
                    ? "该明细数量已全部退款或被在途申请占用"
                    : "订单状态或权威成交金额不支持新增现金售后";
            items.add(new AftersaleEligibilityVO.Item(String.valueOf(item.getOrderItemId()), String.valueOf(item.getSpuId()),
                    item.getSpuName(), item.getPic(), remainingFee, Math.max(0, remainingQuantity),
                    available ? (returnAvailable ? List.of("REFUND_ONLY", "RETURN_REFUND") : List.of("REFUND_ONLY")) : List.of(),
                    available && returnAvailable && sevenDayPolicyEligible(order,
                            financial.allocations().get(item.getOrderItemId()), now), reasonOptions(), unavailable));
        }
        AftersaleEligibilityVO result = new AftersaleEligibilityVO();
        result.setOrderId(String.valueOf(orderId)); result.setItems(items); result.setRefundableFreightFee(0L);
        result.setDeadline(deadline == null ? null : deadline.toString()); result.setServerTime(now.toString());
        result.setVersion(order.getVersion() == null ? 1 : order.getVersion().intValue());
        return result;
    }

    private AftersaleEligibilityVO unavailableEligibility(Order order,List<OrderItem> rows,Instant now,Instant deadline,boolean denied) {
        AftersaleEligibilityVO result=new AftersaleEligibilityVO();
        result.setOrderId(order.getOrderId().toString());result.setDeadline(deadline==null ? null : deadline.toString());
        result.setServerTime(now.toString());result.setVersion(order.getVersion()==null ? 1 : order.getVersion().intValue());
        result.setRefundableFreightFee(0L);
        result.setItems(rows.stream().map(item -> new AftersaleEligibilityVO.Item(item.getOrderItemId().toString(),item.getSpuId().toString(),
                item.getSpuName(),item.getPic(),denied ? 0L : null,denied ? 0 : null,List.of(),false,List.of(),
                denied ? "当前订单未付款或已关闭，不允许申请售后；额度0表示当前不可申请，不是实付金额"
                       : "订单缺少可核验的行成交分摊或售后台账，金额和数量未知，暂不能申请售后")).toList());
        return result;
    }

    @Transactional(rollbackFor=Exception.class,isolation=Isolation.READ_COMMITTED)
    public AftersaleVO requestPlatform(UserInfoInTokenBO identity,String rawId,String key,ReasonInput input) {
        long user=consumerOrderQueryService.requireConsumerUserId(identity),id=parseLeafId(rawId,"aftersaleId");
        if(!IDEMPOTENCY_KEY.matcher(key==null?"":key).matches()) throw field("Idempotency-Key","请使用有效原操作键");
        if(input==null || input.getVersion()==null || input.getVersion()<1 || input.getReason()==null
                || input.getReason().isBlank() || input.getReason().length()>500 || input.getReason().chars().anyMatch(Character::isISOControl))
            throw field("body","请提供版本和介入原因");
        rejectUnknownFields(input);
        String path="/mall4cloud_order/a/aftersales/"+id+"/platform-review";
        var operation=beginOperation(user,path,key,digest("POST\n"+path+"\n"+input.getVersion()+"\n"+input.getReason()));
        if("COMPLETED".equals(operation.getStatus())) return restoreWithFreshEvidence(operation.getResultJson(),user);
        var visible=aftersaleMapper.getOwned(id,user);
        if(visible==null) throw ApiV1Exception.rejected("NOT_FOUND");
        aftersaleMapper.insertFulfillmentGuard(visible.getOrderId());
        if(!Objects.equals(aftersaleMapper.lockFulfillmentGuard(visible.getOrderId()),visible.getOrderId())) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        var order=orderQueryMapper.selectOwnedOrderForUpdate(visible.getOrderId(),user);
        var after=aftersaleMapper.lockOwned(id,user);
        if(order==null || after==null) throw ApiV1Exception.rejected("NOT_FOUND");
        if(!Objects.equals(after.getVersion(),input.getVersion())) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(!Set.of("PENDING_REVIEW","REJECTED").contains(after.getStatus()) || aftersaleMapper.hasUnresolvedRefund(id)
                || after.getRefundAuthorizationId()!=null || after.getRefundId()!=null || aftersaleMapper.hasPlatformDecision(id))
            throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        var lines=aftersaleMapper.listItems(List.of(id),user);
        if(lines==null || lines.isEmpty()) throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        if("REJECTED".equals(after.getStatus())) {
            var financial=financialState(order,user,orderQueryMapper.selectOwnedOrderItems(List.of(order.getOrderId()),user));
            var original=new AftersaleApplyRequest();
            original.setItems(lines.stream().map(line->{var item=new AftersaleApplyRequest.Line();item.setOrderItemId(line.getOrderItemId().toString());item.setQuantity(line.getQuantity());item.setRefundGoodsFee(line.getRefundGoodsFee());return item;}).toList());
            requestedItems(original,order,user,financial);
            if(aftersaleMapper.restoreReleasedReservations(id,user)!=lines.size()) throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        } else if(aftersaleMapper.countReserved(id,user)!=lines.size()) throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        if(aftersaleMapper.changeStatus(id,after.getShopId(),input.getVersion(),after.getStatus(),"PLATFORM_PENDING",null,null,null)!=1)
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        var event=new AftersaleEventEntity();event.setAftersaleId(id);event.setCode("CONSUMER_REQUESTED_PLATFORM");
        event.setTitle("消费者已申请平台介入");event.setContent(input.getReason());event.setActorType("CONSUMER");
        if(aftersaleMapper.insertEvent(event)!=1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        consumerMessages.aftersale(event.getEventId());
        var result=ownedProjection(id,user);completeOperation(user,path,key,result);return result;
    }

    private void validateApplication(AftersaleApplyRequest request, Order order) {
        if (request.getItems() == null || request.getItems().isEmpty() || request.getItems().size() > 100) {
            throw field("items", "售后明细数量范围为1至100");
        }
        if (request.getVersion() == null || request.getVersion() < 1 || request.getVersion() > Integer.MAX_VALUE) {
            throw field("version", "version 必须是正整数");
        }
        if (request.getType() == null || !APPLY_TYPES.contains(request.getType())) throw field("type", "售后类型无效");
        if (request.getReasonCode() == null || !REASONS.contains(request.getReasonCode())) throw field("reasonCode", "售后原因无效");
        if (request.getDescription() == null || request.getDescription().codePointCount(0, request.getDescription().length()) > 500
                || request.getDescription().chars().anyMatch(Character::isISOControl)) {
            throw field("description", "description 最多500字符且不能包含控制字符");
        }
        if (request.getRefundFreightFee() == null || request.getRefundFreightFee() < 0
                || request.getRefundFreightFee() > MAX_FEE) throw field("refundFreightFee", "运费退款金额无效");
        if (request.getRefundFreightFee() != 0) throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        if (request.getEvidenceFileIds() == null || request.getEvidenceFileIds().size() > 9) {
            throw field("evidenceFileIds", "凭证列表最多9项");
        }
        List<String> evidence = request.getEvidenceFileIds();
        if (evidence.stream().anyMatch(id -> !validLeafId(id)) || evidence.stream().distinct().count() != evidence.size()) {
            throw field("evidenceFileIds", "凭证ID必须为不重复的正十进制字符串");
        }
        if (!eligibleOrderStatus(order.getStatus()) || !Integer.valueOf(1).equals(order.getIsPayed())) {
            throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        }
    }

    private List<AftersaleItemEntity> requestedItems(AftersaleApplyRequest request, Order order, long userId,
                                                      FinancialState financial) {
        Map<Long, OrderItem> ownedItems = financial.orderItems().stream().collect(Collectors.toMap(OrderItem::getOrderItemId, item -> item));
        Set<Long> seen = new java.util.HashSet<>();
        List<AftersaleItemEntity> result = new ArrayList<>();
        for (int i = 0; i < request.getItems().size(); i++) {
            AftersaleApplyRequest.Line requestLine = request.getItems().get(i);
            String path = "items[" + i + "]";
            if (requestLine == null) throw field(path, "售后明细不能为空");
            rejectUnknownFields(requestLine);
            if (requestLine.getOrderItemId() == null || !validLeafId(requestLine.getOrderItemId())) {
                throw field(path + ".orderItemId", "订单明细ID必须是正十进制字符串");
            }
            long itemId = parseLeafId(requestLine.getOrderItemId(), path + ".orderItemId");
            if (!seen.add(itemId)) throw field(path + ".orderItemId", "同一订单明细不能重复提交");
            OrderItem orderItem = ownedItems.get(itemId);
            if (orderItem == null) throw ApiV1Exception.rejected("NOT_FOUND");
            Integer quantity = requestLine.getQuantity();
            if (quantity == null || quantity < 1 || quantity > 999) throw ApiV1Exception.rejected("QUANTITY_INVALID");
            Long requestedFee = requestLine.getRefundGoodsFee();
            if (requestedFee == null || requestedFee < 0 || requestedFee > MAX_FEE) {
                throw field(path + ".refundGoodsFee", "商品退款金额必须是整数分");
            }
            LineFinancial line = financial.lines().get(itemId);
            if (line == null) throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
            int consumedQuantity = Math.addExact(line.refundedQuantity(), line.reservedQuantity());
            int remainingQuantity = orderItem.getCount() - consumedQuantity;
            if (quantity > remainingQuantity) throw ApiV1Exception.rejected("REFUND_QUANTITY_EXCEEDED");
            long remainingFee = line.paidFee() - line.refundedFee() - line.reservedFee();
            long quantityCap = feeForUnitRange(remainingFee, remainingQuantity, 0, quantity);
            if (requestedFee > remainingFee || requestedFee > quantityCap) throw ApiV1Exception.rejected("REFUND_EXCEEDS_PAID");
            if (requestedFee == 0 && line.paidFee()!=0) {
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", path + ".refundGoodsFee",
                        "现金售后商品退款金额必须大于0");
            }
            AftersaleItemEntity applied = new AftersaleItemEntity();
            applied.setOrderId(order.getOrderId()); applied.setOrderItemId(itemId); applied.setUserId(userId);
            applied.setQuantity(quantity); applied.setRefundGoodsFee(requestedFee);
            result.add(applied);
        }
        return result;
    }

    private FinancialState financialState(Order order, long userId, List<OrderItem> orderItems) {
        if (orderItems == null || orderItems.isEmpty() || !eligibleOrderStatus(order.getStatus())
                || !Integer.valueOf(1).equals(order.getIsPayed())) throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroupByOrder(order.getOrderId(), userId);
        OrderSettlementSnapshot snapshot = checkoutMapper.getOrderSettlementSnapshot(order.getOrderId(), userId);
        if (group == null || !"PAID".equals(group.getStatus()) || group.getSettlementAttemptId() == null
                || group.getOrderPayableFee() == null || snapshot == null
                || snapshot.getGoodsFee() == null || snapshot.getDiscountFee() == null || snapshot.getPointsFee() == null
                || snapshot.getFreightFee() == null || snapshot.getPayableFee() == null
                || snapshot.getGoodsFee() < 0 || snapshot.getDiscountFee() < 0 || snapshot.getPointsFee() < 0
                || snapshot.getFreightFee() < 0 || snapshot.getPayableFee() < 0
                || snapshot.getQuoteId() == null || !Objects.equals(snapshot.getOrderId(), order.getOrderId())
                || !Objects.equals(snapshot.getUserId(), userId) || !Objects.equals(snapshot.getShopId(), order.getShopId())
                || !OrderSettlementSources.trusted(snapshot.getSource())
                || !Objects.equals(snapshot.getPayableFee(), group.getOrderPayableFee())) {
            throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        }
        List<Long> itemIds = orderItems.stream().map(OrderItem::getOrderItemId).toList();
        List<OrderItemSettlementSnapshot> allocations = checkoutMapper.getOrderItemSettlementSnapshots(order.getOrderId(), userId);
        if (allocations == null || allocations.size() != orderItems.size()) throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        Map<Long, OrderItemSettlementSnapshot> allocationById = allocations.stream()
                .collect(Collectors.toMap(OrderItemSettlementSnapshot::getOrderItemId, value -> value));
        long paidGoods = 0;
        for (OrderItem item : orderItems) {
            OrderItemSettlementSnapshot allocation = allocationById.get(item.getOrderItemId());
            if (item.getCount() == null || item.getCount() <= 0 || allocation == null
                    || allocation.getPaidGoodsFee() == null || allocation.getPaidGoodsFee() < 0
                    || !Objects.equals(allocation.getOrderId(), order.getOrderId())
                    || !Objects.equals(allocation.getUserId(), userId)
                    || !Objects.equals(allocation.getShopId(), order.getShopId())
                    || !Objects.equals(item.getCount(), allocation.getQuantity())
                    || !OrderSettlementSources.trusted(allocation.getSource())
                    || !Objects.equals(snapshot.getQuoteId(), allocation.getQuoteId())) {
                throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
            }
            paidGoods = Math.addExact(paidGoods, allocation.getPaidGoodsFee());
        }
        if (Math.addExact(paidGoods, snapshot.getFreightFee()) != group.getOrderPayableFee()
                || paidGoods != snapshot.getGoodsFee() - snapshot.getDiscountFee() - snapshot.getPointsFee()) {
            throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        }
        List<OrderItemRefundTotal> totals = itemIds.isEmpty() ? List.of() : checkoutMapper.getOrderItemRefundTotals(itemIds, userId);
        Map<Long, OrderItemRefundTotal> totalsById = totals == null ? Map.of()
                : totals.stream().collect(Collectors.toMap(OrderItemRefundTotal::getOrderItemId, value -> value));
        Map<Long, LineFinancial> lines = new LinkedHashMap<>();
        for (OrderItem item : orderItems) {
            OrderItemSettlementSnapshot allocation = allocationById.get(item.getOrderItemId());
            OrderItemRefundTotal total = totalsById.get(item.getOrderItemId());
            long refundedFee = total == null || total.getRefundedFee() == null ? 0L : total.getRefundedFee();
            int refundedQuantity = total == null || total.getRefundedQuantity() == null ? 0 : total.getRefundedQuantity();
            long reservedFee = total == null || total.getReservedFee() == null ? 0L : total.getReservedFee();
            int reservedQuantity = total == null || total.getReservedQuantity() == null ? 0 : total.getReservedQuantity();
            int consumedQuantity = Math.addExact(refundedQuantity, reservedQuantity);
            long consumedFee = Math.addExact(refundedFee, reservedFee);
            if (refundedFee < 0 || reservedFee < 0 || refundedQuantity < 0 || reservedQuantity < 0
                    || consumedFee > allocation.getPaidGoodsFee() || consumedQuantity > item.getCount()) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            lines.put(item.getOrderItemId(), new LineFinancial(allocation.getPaidGoodsFee(), refundedFee,
                    refundedQuantity, reservedFee, reservedQuantity));
        }
        return new FinancialState(orderItems, Map.copyOf(lines), Map.copyOf(allocationById));
    }

    private AftersaleVO ownedProjection(long aftersaleId, long userId) {
        AftersaleEntity application = aftersaleMapper.getOwned(aftersaleId, userId);
        if (application == null) throw ApiV1Exception.rejected("NOT_FOUND");
        List<AftersaleItemEntity> items = aftersaleMapper.listItems(List.of(aftersaleId), userId);
        List<AftersaleFileEntity> files = aftersaleMapper.listFiles(List.of(aftersaleId), userId);
        List<AftersaleEventEntity> events = aftersaleMapper.listEvents(List.of(aftersaleId));
        return toVO(application, items == null ? List.of() : items, files == null ? List.of() : files,
                events == null ? List.of() : events);
    }

    private AftersaleVO toVO(AftersaleEntity entity, List<AftersaleItemEntity> lines,
                             List<AftersaleFileEntity> files, List<AftersaleEventEntity> events) {
        AftersaleVO vo = new AftersaleVO();
        vo.setAftersaleId(String.valueOf(entity.getAftersaleId())); vo.setOrderId(String.valueOf(entity.getOrderId()));
        vo.setShopId(String.valueOf(entity.getShopId())); vo.setStatus(entity.getStatus()); vo.setType(entity.getType());
        vo.setItems(lines.stream().map(line -> new AftersaleVO.Line(String.valueOf(line.getOrderItemId()),
                line.getQuantity(), line.getRefundGoodsFee())).toList());
        vo.setRefundGoodsFee(entity.getRefundGoodsFee()); vo.setRefundFreightFee(entity.getRefundFreightFee());
        vo.setRefundTotalFee(Math.addExact(entity.getRefundGoodsFee(), entity.getRefundFreightFee()));
        vo.setReasonCode(entity.getReasonCode()); vo.setDescription(entity.getDescription());
        vo.setEvidence(files.stream().map(this::toEvidence).toList());
        vo.setCreatedAt(iso(entity.getCreateTime())); vo.setReviewDeadline(iso(entity.getReviewDeadline()));
        AftersaleReturnEntity returnRow = aftersaleMapper.getReturnInfo(entity.getAftersaleId());
        vo.setReturnAddress(returnRow == null ? null : parseReturnAddress(returnRow.getReturnAddressJson()));
        vo.setReturnInfo(returnRow == null || returnRow.getCarrierCode() == null ? null
                : new AftersaleVO.ReturnInfo(returnRow.getPickupAppointmentId()==null ? "SELF_SEND" : "PICKUP", returnRow.getCarrierCode(), returnRow.getTrackingNumber(), returnRow.getPickupAppointmentId()==null ? null : returnRow.getPickupAppointmentId().toString()));
        vo.setTimeline(events.stream().map(event -> new AftersaleVO.TimelineEvent(iso(event.getCreateTime()), event.getCode(),
                event.getTitle(), event.getContent(), event.getActorType())).toList());
        boolean refundInProgress = aftersaleMapper.hasUnresolvedRefund(entity.getAftersaleId());
        vo.setRefundId(entity.getRefundId());
        if (Long.valueOf(0).equals(vo.getRefundTotalFee()) && entity.getRefundId() != null) {
            vo.setRightsSettlement(marketingRefundOutbox.result(entity.getRefundId(), entity.getUserId()));
        }
        if ("PENDING_REVIEW".equals(entity.getStatus()) && !refundInProgress) vo.setAvailableActions(List.of("CANCEL","REQUEST_PLATFORM"));
        else if ("REJECTED".equals(entity.getStatus()) && !refundInProgress && !aftersaleMapper.hasPlatformDecision(entity.getAftersaleId())) vo.setAvailableActions(List.of("REQUEST_PLATFORM"));
        else if ("WAIT_RETURN".equals(entity.getStatus()) && returnRow != null && returnRow.getSubmittedAt() == null) vo.setAvailableActions(testPickupEnabled && "RETURN_REFUND".equals(entity.getType()) ? List.of("SEND_RETURN","BOOK_PICKUP") : List.of("SEND_RETURN"));
        else vo.setAvailableActions(List.of());
        vo.setRejectionReason(entity.getRejectionReason()); vo.setVersion(entity.getVersion());
        return vo;
    }

    public AftersaleVO merchantProjection(long aftersaleId, long shopId, UserInfoInTokenBO merchantIdentity) {
        if (merchantIdentity == null || !Objects.equals(merchantIdentity.getSysType(), 1)
                || !Objects.equals(merchantIdentity.getTenantId(), shopId)
                || merchantIdentity.getUserId() == null || merchantIdentity.getUserId() <= 0)
            throw ApiV1Exception.rejected("FORBIDDEN");
        AftersaleEntity application = aftersaleMapper.getMerchant(aftersaleId, shopId);
        if (application == null) throw ApiV1Exception.rejected("NOT_FOUND");
        List<AftersaleItemEntity> items = aftersaleMapper.listMerchantItems(List.of(aftersaleId), shopId);
        List<AftersaleFileEntity> files = aftersaleMapper.listFiles(List.of(aftersaleId), application.getUserId());
        List<AftersaleEventEntity> events = aftersaleMapper.listEvents(List.of(aftersaleId));
        AftersaleVO result = toVO(application, items == null ? List.of() : items, files == null ? List.of() : files,
                events == null ? List.of() : events);
        AftersaleReturnEntity returnRow = aftersaleMapper.getReturnInfo(aftersaleId);
        result.setInspectionEvidence(inspectionEvidence(returnRow, aftersaleId, shopId, merchantIdentity));
        return result;
    }

    /** Claims already READY merchant evidence within the caller's Seata global transaction. */
    public List<FileReferenceVO> claimInspectionEvidence(UserInfoInTokenBO identity, long aftersaleId, List<String> rawFileIds) {
        if (rawFileIds == null || rawFileIds.isEmpty()) return List.of();
        if (RootContext.getXID() == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (identity == null || !Objects.equals(identity.getSysType(), 1) || identity.getTenantId() == null
                || identity.getTenantId() <= 0 || identity.getUserId() == null || identity.getUserId() <= 0)
            throw ApiV1Exception.rejected("FORBIDDEN");
        if (rawFileIds.size() > 9 || rawFileIds.stream().anyMatch(Objects::isNull)
                || rawFileIds.stream().distinct().count() != rawFileIds.size())
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "evidenceFileIds", "验货凭证最多9个且不能重复");
        List<Long> ids = rawFileIds.stream().map(id -> parseLeafId(id, "evidenceFileIds")).toList();
        String contextId = Long.toString(aftersaleId);
        FileReferenceRequest request = new FileReferenceRequest();
        request.setFileIds(ids); request.setScene("AFTERSALE_INSPECTION");
        request.setReferenceType("ORDER_AFTERSALE_INSPECTION"); request.setReferenceId(contextId);
        request.setContextId(contextId); request.setOwnerSysType(1); request.setOwnerUserId(identity.getUserId());
        request.setTenantId(identity.getTenantId()); request.setOperatorSysType(1);
        request.setOperatorUserId(identity.getUserId()); request.setOperatorTenantId(identity.getTenantId());
        final ServerResponseEntity<List<FileReferenceVO>> response;
        try { response = fileReferenceFeignClient.claim(request); }
        catch (RuntimeException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (response == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!response.isSuccess() || response.getData() == null) {
            String code = response.getCode();
            if (code != null && Set.of("NOT_FOUND", "FILE_NOT_READY", "FORBIDDEN", "AFTERSALE_STATE_CONFLICT", "VALIDATION_FAILED").contains(code))
                throw ApiV1Exception.rejected(code);
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        Map<Long, FileReferenceVO> verified = response.getData().stream().filter(Objects::nonNull)
                .collect(Collectors.toMap(FileReferenceVO::getFileId, value -> value, (left, right) -> left));
        if (verified.size() != ids.size() || !verified.keySet().equals(Set.copyOf(ids)))
            throw ApiV1Exception.rejected("FILE_NOT_READY");
        for (Long id : ids) {
            FileReferenceVO file = verified.get(id);
            if (!"AFTERSALE_INSPECTION".equals(file.getScene()) || !"READY".equals(file.getStatus())
                    || !"CLEAN".equals(file.getScanState()) || !Boolean.TRUE.equals(file.getPrivateFile())
                    || !contextId.equals(file.getContextId()) || file.getContentType() == null
                    || file.getSize() == null || file.getSize() <= 0 || !inspectionMimeAllowed(file.getContentType(), file.getSize()))
                throw ApiV1Exception.rejected("FILE_NOT_READY");
        }
        return ids.stream().map(verified::get).toList();
    }

    private List<AftersaleVO.Evidence> inspectionEvidence(AftersaleReturnEntity returnRow, long aftersaleId,
                                                          long shopId, UserInfoInTokenBO identity) {
        if (returnRow == null || returnRow.getInspectionJson() == null) return List.of();
        try {
            var values = objectMapper.readTree(returnRow.getInspectionJson()).path("evidenceFileIds");
            if (!values.isArray() || values.size() > 9) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            var metadataValues = objectMapper.readTree(returnRow.getInspectionJson()).path("evidenceMetadata");
            Map<String, FileReferenceVO> metadataById = new java.util.HashMap<>();
            if (metadataValues.isArray()) for (var metadata : metadataValues) {
                if (!metadata.path("fileId").isTextual() || !metadata.path("contentType").isTextual()
                        || !metadata.path("size").canConvertToLong()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                FileReferenceVO item = new FileReferenceVO(); item.setFileId(Long.parseLong(metadata.path("fileId").asText()));
                item.setContentType(metadata.path("contentType").asText()); item.setSize(metadata.path("size").asLong());
                if (metadataById.put(metadata.path("fileId").asText(), item) != null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            if (metadataById.size() != values.size()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            List<AftersaleVO.Evidence> result = new ArrayList<>(); Set<String> seen = new java.util.HashSet<>();
            for (var value : values) {
                if (!value.isTextual()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                String rawId = value.asText(); long fileId = parseLeafId(rawId, "evidenceFileIds");
                if (!seen.add(rawId)) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                FileReferenceVO metadata = metadataById.get(rawId);
                if (metadata == null || !inspectionMimeAllowed(metadata.getContentType(), metadata.getSize()))
                    throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                if (RootContext.getXID() != null) {
                    // The just-written inspection JSON is not globally committed yet, so do not
                    // ask the file service to authorize a read against another order branch.
                    // The merchant's subsequent detail read receives the signed URL after commit.
                    result.add(new AftersaleVO.Evidence(rawId, null, null,
                            metadata.getContentType(), metadata.getSize(), "READY", null));
                    continue;
                }
                FileReferenceAccessRequest request = new FileReferenceAccessRequest();
                request.setFileId(fileId); request.setReferenceType("ORDER_AFTERSALE_INSPECTION");
                request.setReferenceId(Long.toString(aftersaleId)); request.setContextId(Long.toString(aftersaleId));
                request.setOperatorSysType(1); request.setOperatorUserId(identity.getUserId()); request.setOperatorTenantId(shopId);
                final ServerResponseEntity<String> response;
                try { response = fileReferenceFeignClient.signedRead(request); }
                catch (RuntimeException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
                if (response == null || !response.isSuccess() || response.getData() == null || response.getData().isBlank())
                    throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                result.add(new AftersaleVO.Evidence(rawId, response.getData(), null,
                        metadata.getContentType(), metadata.getSize(), "READY", null));
            }
            return List.copyOf(result);
        } catch (ApiV1Exception ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    private boolean inspectionMimeAllowed(String mime, long size) {
        if (mime == null) return false;
        long mib = 1024L * 1024L;
        return switch (mime) {
            case "image/jpeg", "image/png", "image/webp" -> size <= 10 * mib;
            case "video/mp4" -> size <= 50 * mib;
            default -> false;
        };
    }

    private AftersaleVO.ReturnAddress parseReturnAddress(String json) {
        if (json == null) return null;
        try { return objectMapper.readValue(json, AftersaleVO.ReturnAddress.class); }
        catch (IOException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private void requireReturnReady(Order order) {
        if (!returnReady(order)) throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
    }

    private boolean shouldAutoApproveSevenDayReturn(AftersaleApplyRequest request, Order order,
                                                    FinancialState financial, List<AftersaleItemEntity> lines,
                                                    Instant now) {
        if (!"RETURN_REFUND".equals(request.getType()) || !SEVEN_DAY_REASONS.contains(request.getReasonCode())
                || !Objects.equals(order.getStatus(), OrderStatus.SUCCESS.value())
                || order.getFinallyTime() == null || !withinSevenDayWindow(order.getFinallyTime(), now)
                || lines == null || lines.isEmpty()) return false;
        return lines.stream().allMatch(line -> sevenDayPolicySnapshotEligible(
                financial.allocations().get(line.getOrderItemId())));
    }

    private boolean sevenDayPolicyEligible(Order order, OrderItemSettlementSnapshot allocation, Instant now) {
        return order != null && Objects.equals(order.getStatus(), OrderStatus.SUCCESS.value())
                && order.getFinallyTime() != null && withinSevenDayWindow(order.getFinallyTime(), now)
                && sevenDayPolicySnapshotEligible(allocation);
    }

    private boolean sevenDayPolicySnapshotEligible(OrderItemSettlementSnapshot allocation) {
        if (allocation == null || allocation.getReturnPolicySnapshotJson() == null) return false;
        try {
            var snapshot = objectMapper.readTree(allocation.getReturnPolicySnapshotJson());
            var exclusions = snapshot.path("exclusions");
            return snapshot.path("version").asInt(-1) == 1
                    && "SERVER_PURCHASE_POLICY".equals(snapshot.path("source").asText())
                    && snapshot.path("evidenceComplete").asBoolean(false)
                    && snapshot.path("productSupportsSevenDay").asBoolean(false)
                    && snapshot.path("shopSevenDayPromise").asBoolean(false)
                    && snapshot.path("effective").asBoolean(false)
                    && exclusions.isArray() && exclusions.isEmpty()
                    && snapshot.path("capturedAt").isTextual() && !snapshot.path("capturedAt").asText().isBlank();
        } catch (IOException ex) {
            return false;
        }
    }

    static boolean withinSevenDayWindow(Date receivedAt, Instant now) {
        if (receivedAt == null || now == null) return false;
        Instant received = receivedAt.toInstant();
        return !now.isBefore(received) && !now.isAfter(received.plus(168, ChronoUnit.HOURS));
    }

    private AftersaleVO.ReturnAddress loadReturnAddressSnapshot(Long shopId) {
        if (shopId == null || shopDetailFeignClient == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        try {
            var response = shopDetailFeignClient.getReturnAddressByShopId(shopId);
            ShopReturnAddressVO address = response == null || !response.isSuccess() ? null : response.getData();
            if (address == null || !Objects.equals(address.getShopId(), shopId) || address.getAddrId() == null
                    || address.getAddrId() <= 0 || address.getVersion() == null || address.getVersion() < 1
                    || blank(address.getConsignee()) || blank(address.getMobile()) || blank(address.getProvinceId())
                    || blank(address.getCityId()) || blank(address.getAreaId()) || blank(address.getProvince())
                    || blank(address.getCity()) || blank(address.getArea()) || blank(address.getAddr())) {
                throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
            }
            return new AftersaleVO.ReturnAddress(Long.toString(address.getAddrId()), address.getVersion(),
                    address.getConsignee(), address.getMobile(), address.getProvinceId(), address.getCityId(),
                    address.getAreaId(), address.getProvince(), address.getCity(), address.getArea(), address.getAddr(),
                    0, address.getPostCode(), null);
        } catch (ApiV1Exception ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    private boolean blank(String value) { return value == null || value.isBlank(); }

    private boolean returnReady(Order order) {
        if (orderShippingMapper == null || shopDetailFeignClient == null || order.getShopId() == null
                || Objects.equals(order.getDeliveryType(), 3)
                || !(Objects.equals(order.getStatus(), OrderStatus.CONSIGNMENT.value())
                || Objects.equals(order.getStatus(), OrderStatus.SUCCESS.value()))) return false;
        if (orderShippingMapper.getShipment(order.getOrderId(), order.getShopId()) == null) return false;
        try {
            var response = shopDetailFeignClient.getReturnAddressByShopId(order.getShopId());
            ShopReturnAddressVO address = response == null || !response.isSuccess() ? null : response.getData();
            return address != null && Objects.equals(address.getShopId(), order.getShopId())
                    && address.getAddrId() != null && address.getAddrId() > 0;
        } catch (RuntimeException ex) { return false; }
    }

    private Map<Long, List<AftersaleItemEntity>> itemsById(List<Long> ids, long userId) {
        if (ids == null || ids.isEmpty()) return Map.of();
        List<AftersaleItemEntity> rows = aftersaleMapper.listItems(ids, userId);
        return rows == null ? Map.of() : rows.stream().collect(Collectors.groupingBy(AftersaleItemEntity::getAftersaleId));
    }

    private Map<Long, List<AftersaleEventEntity>> eventsById(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        List<AftersaleEventEntity> rows = aftersaleMapper.listEvents(ids);
        return rows == null ? Map.of() : rows.stream().collect(Collectors.groupingBy(AftersaleEventEntity::getAftersaleId));
    }

    private Map<Long, List<AftersaleFileEntity>> filesById(List<Long> ids, long userId) {
        if (ids == null || ids.isEmpty()) return Map.of();
        List<AftersaleFileEntity> rows = aftersaleMapper.listFiles(ids, userId);
        return rows == null ? Map.of() : rows.stream().collect(Collectors.groupingBy(AftersaleFileEntity::getAftersaleId));
    }

    private List<AftersaleFileEntity> claimEvidence(long userId, List<String> rawFileIds, String referenceId) {
        if (rawFileIds == null || rawFileIds.isEmpty()) return List.of();
        List<Long> fileIds = rawFileIds.stream().map(id -> parseLeafId(id, "evidenceFileIds")).toList();
        FileReferenceRequest request = fileReferenceRequest(userId, fileIds, referenceId);
        final com.mall4j.cloud.common.response.ServerResponseEntity<List<FileReferenceVO>> response;
        try {
            response = fileReferenceFeignClient.claim(request);
        } catch (RuntimeException ex) {
            releaseEvidence(userId, rawFileIds, referenceId);
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if (response == null || !response.isSuccess() || response.getData() == null) {
            releaseEvidence(userId, rawFileIds, referenceId);
            String code = response == null ? null : response.getCode();
            if ("NOT_FOUND".equals(code) || "FILE_NOT_READY".equals(code) || "VALIDATION_FAILED".equals(code)) {
                throw ApiV1Exception.rejected(code);
            }
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        Map<Long, FileReferenceVO> verified = response.getData().stream().filter(Objects::nonNull)
                .collect(Collectors.toMap(FileReferenceVO::getFileId, value -> value, (left, right) -> left));
        if (verified.size() != fileIds.size() || !verified.keySet().equals(Set.copyOf(fileIds))) {
            releaseEvidence(userId, rawFileIds, referenceId);
            throw ApiV1Exception.rejected("FILE_NOT_READY");
        }
        List<AftersaleFileEntity> result = new ArrayList<>(fileIds.size());
        for (Long fileId : fileIds) {
            FileReferenceVO metadata = verified.get(fileId);
            String contentType = metadata.getContentType() == null ? "" : metadata.getContentType().toLowerCase(java.util.Locale.ROOT);
            if (!"AFTERSALE".equals(metadata.getScene()) || !"READY".equals(metadata.getStatus())
                    || !Set.of("image/jpeg", "image/png", "video/mp4").contains(contentType)
                    || metadata.getSize() == null || metadata.getSize() <= 0 || metadata.getSize() > 10L * 1024L * 1024L) {
                releaseEvidence(userId, rawFileIds, referenceId);
                throw ApiV1Exception.rejected("FILE_NOT_READY");
            }
            AftersaleFileEntity row = new AftersaleFileEntity();
            row.setFileId(fileId); row.setUserId(userId); row.setReferenceId(referenceId);
            row.setContentType(contentType); row.setSize(metadata.getSize());
            result.add(row);
        }
        return result;
    }

    private AftersaleVO.Evidence toEvidence(AftersaleFileEntity file) {
        FileReferenceAccessRequest request = new FileReferenceAccessRequest();
        request.setFileId(file.getFileId()); request.setReferenceType("ORDER_AFTERSALE");
        request.setReferenceId(file.getReferenceId());
        try {
            var response = fileReferenceFeignClient.signedRead(request);
            if (response == null || !response.isSuccess() || response.getData() == null || response.getData().isBlank()) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            return new AftersaleVO.Evidence(String.valueOf(file.getFileId()), response.getData(), null,
                    file.getContentType(), file.getSize(), "READY", null);
        } catch (ApiV1Exception ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    private void releaseEvidence(long userId, List<String> rawFileIds, String referenceId) {
        // A propagated XID coordinates the file claim and order writes. In that case
        // manual release could discard a reference while the global result is UNKNOWN.
        if (RootContext.getXID() != null) return;
        if (rawFileIds == null || rawFileIds.isEmpty() || referenceId == null) return;
        try {
            List<Long> fileIds = rawFileIds.stream().filter(this::validLeafId).map(Long::parseLong).toList();
            if (fileIds.isEmpty()) return;
            fileReferenceFeignClient.release(fileReferenceRequest(userId, fileIds, referenceId));
        } catch (RuntimeException ignored) {
            // Best-effort compensation; the deterministic reference ID makes a retry idempotent.
        }
    }

    private void releaseEvidenceOnRollback(long userId, List<String> rawFileIds, String referenceId) {
        if (RootContext.getXID() != null || rawFileIds == null || rawFileIds.isEmpty() || referenceId == null
                || !TransactionSynchronizationManager.isSynchronizationActive()) return;
        List<String> ids = List.copyOf(rawFileIds);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                // Commit/UNKNOWN must retain the reference. Only a confirmed rollback
                // may compensate a claim made in the independent file-service transaction.
                if (status == STATUS_ROLLED_BACK) releaseEvidence(userId, ids, referenceId);
            }
        });
    }

    private FileReferenceRequest fileReferenceRequest(long userId, List<Long> fileIds, String referenceId) {
        FileReferenceRequest request = new FileReferenceRequest();
        request.setFileIds(fileIds); request.setScene("AFTERSALE"); request.setReferenceType("ORDER_AFTERSALE");
        request.setReferenceId(referenceId); request.setOwnerSysType(0); request.setOwnerUserId(userId);
        request.setTenantId(null);
        return request;
    }

    private String fileReferenceId(long userId, String key) {
        return "af_" + digest(userId + "\n" + APPLY_PATH + "\n" + key).substring(0, 48);
    }

    private CheckoutOrderOperation beginOperation(long userId, String path, String key, String requestDigest) {
        CheckoutOrderOperation operation = new CheckoutOrderOperation();
        operation.setUserId(userId); operation.setOperationPath(path); operation.setIdempotencyKey(key);
        operation.setRequestDigest(requestDigest);
        try { checkoutMapper.insertOrderOperation(operation); }
        catch (DuplicateKeyException duplicate) { /* Lock and verify the persisted claim below. */ }
        CheckoutOrderOperation saved = checkoutMapper.lockOrderOperation(userId, path, key);
        if (saved == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!MessageDigest.isEqual(saved.getRequestDigest().getBytes(StandardCharsets.US_ASCII),
                requestDigest.getBytes(StandardCharsets.US_ASCII))) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if (!"PROCESSING".equals(saved.getStatus()) && !"COMPLETED".equals(saved.getStatus())) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return saved;
    }

    private void completeOperation(long userId, String path, String key, AftersaleVO result) {
        try {
            com.fasterxml.jackson.databind.node.ObjectNode stored = objectMapper.valueToTree(result);
            if (stored.get("evidence") instanceof com.fasterxml.jackson.databind.node.ArrayNode evidence) {
                evidence.forEach(file -> {
                    if (file instanceof com.fasterxml.jackson.databind.node.ObjectNode object) object.putNull("url");
                });
            }
            if (checkoutMapper.completeOrderOperation(userId, path, key, objectMapper.writeValueAsString(stored)) != 1) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
        } catch (ApiV1Exception ex) { throw ex; }
        catch (Exception ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private AftersaleVO restore(String json) {
        try { return objectMapper.readValue(json, AftersaleVO.class); }
        catch (IOException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private AftersaleVO restoreWithFreshEvidence(String json, long userId) {
        AftersaleVO result = restore(json);
        if (result.getEvidence() == null || result.getEvidence().isEmpty()) return result;
        long aftersaleId = parseLeafId(result.getAftersaleId(), "aftersaleId");
        List<AftersaleFileEntity> files = aftersaleMapper.listFiles(List.of(aftersaleId), userId);
        if (files == null || files.size() != result.getEvidence().size()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        result.setEvidence(files.stream().map(this::toEvidence).toList());
        return result;
    }

    private List<AftersaleEligibilityVO.ReasonOption> reasonOptions() {
        return List.of(new AftersaleEligibilityVO.ReasonOption("QUALITY", "质量问题", false, false),
                new AftersaleEligibilityVO.ReasonOption("NOT_AS_DESCRIBED", "与描述不符", false, false),
                new AftersaleEligibilityVO.ReasonOption("WRONG_ITEM", "商品错发", false, false),
                new AftersaleEligibilityVO.ReasonOption("NOT_RECEIVED", "未收到商品", false, false),
                new AftersaleEligibilityVO.ReasonOption("CHANGE_MIND", "不想要了", false, false),
                new AftersaleEligibilityVO.ReasonOption("SIZE", "规格不合适", false, false),
                new AftersaleEligibilityVO.ReasonOption("OTHER", "其他", false, false));
    }

    static long feeForUnitRange(long totalFee, int totalQuantity, int offset, int quantity) {
        if (totalQuantity <= 0 || offset < 0 || quantity < 1 || offset + quantity > totalQuantity) {
            throw ApiV1Exception.rejected("REFUND_QUANTITY_EXCEEDED");
        }
        long base = totalFee / totalQuantity;
        long remainder = totalFee % totalQuantity;
        return Math.subtractExact(prefixFee(base, remainder, offset + quantity), prefixFee(base, remainder, offset));
    }

    private static long prefixFee(long base, long remainder, int quantity) {
        return Math.addExact(Math.multiplyExact(base, (long) quantity), Math.min(remainder, quantity));
    }

    private boolean eligibleOrderStatus(Integer status) {
        return Objects.equals(status, OrderStatus.PADYED.value()) || Objects.equals(status, OrderStatus.CONSIGNMENT.value())
                || Objects.equals(status, OrderStatus.SUCCESS.value());
    }

    private long parseLeafId(String raw, String field) {
        if (!validLeafId(raw)) throw field(field, "必须是正十进制 Leaf ID 字符串");
        try { return Long.parseLong(raw); }
        catch (NumberFormatException ex) { throw field(field, "Leaf ID 超出 Long 范围"); }
    }

    private boolean validLeafId(String raw) {
        if (raw == null || !LEAF_ID.matcher(raw).matches()) return false;
        try { return Long.parseLong(raw) > 0; } catch (NumberFormatException ex) { return false; }
    }

    private String iso(Date date) { return date == null ? null : date.toInstant().toString(); }
    private ApiV1Exception field(String name, String message) { return ApiV1Exception.fieldError("VALIDATION_FAILED", name, message); }
    private void rejectUnknownFields(StrictCheckoutRequest request) {
        if (request != null && !request.getUnknownFields().isEmpty()) {
            throw field(request.getUnknownFields().get(0), "请求包含未定义字段");
        }
    }
    private String json(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (Exception ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }
    private String digest(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException("SHA-256 is unavailable", ex); }
    }

    private record FinancialState(List<OrderItem> orderItems, Map<Long, LineFinancial> lines,
                                  Map<Long, OrderItemSettlementSnapshot> allocations) { }
    private record LineFinancial(long paidFee, long refundedFee, int refundedQuantity, long reservedFee, int reservedQuantity) { }
}
