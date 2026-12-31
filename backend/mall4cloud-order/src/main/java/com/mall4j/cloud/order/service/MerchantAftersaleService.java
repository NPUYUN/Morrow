package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopReturnAddressVO;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.dto.AftersaleFileContextRequest;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.merchant.ReturnInspectionInput;
import com.mall4j.cloud.order.dto.merchant.ReviewDecisionInput;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.mapper.MerchantOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.model.AftersaleEntity;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import com.mall4j.cloud.order.model.AftersaleItemEntity;
import com.mall4j.cloud.order.model.AftersaleRefundAuthorization;
import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import com.mall4j.cloud.order.model.AftersaleRefundResultEvent;
import com.mall4j.cloud.order.model.AftersaleRestockOutbox;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.model.OrderItemSettlementSnapshot;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.model.AftersaleReturnEntity;
import com.mall4j.cloud.order.vo.app.AftersalePageVO;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import com.mall4j.cloud.api.order.dto.AftersaleRefundAuthorizationQueryDTO;
import com.mall4j.cloud.api.order.dto.RefundResultEventDTO;
import com.mall4j.cloud.api.order.vo.AftersaleRefundAuthorizationVO;
import com.mall4j.cloud.api.order.vo.AftersaleRestockAuthorizationVO;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import io.seata.core.context.RootContext;
import io.seata.spring.annotation.GlobalTransactional;
import io.seata.tm.api.transaction.TransactionHookAdapter;
import io.seata.tm.api.transaction.TransactionHookManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class MerchantAftersaleService {
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.jdbc.core.JdbcTemplate exchangeJdbc;
    @org.springframework.beans.factory.annotation.Autowired private ConsumerMessageOutbox consumerMessages;
    private static final Logger logger = LoggerFactory.getLogger(MerchantAftersaleService.class);
    private static final Pattern ID=Pattern.compile("^[1-9][0-9]{0,18}$");
    private static final Pattern IDEM=Pattern.compile("^[A-Za-z0-9_-]{16,128}$");
    private static final Set<String> STATUSES=Set.of("PENDING_REVIEW","WAIT_RETURN","RETURNING","WAIT_INSPECTION","REFUNDING","COMPLETED","REJECTED","PLATFORM_PENDING","CLOSED");
    private final MerchantOrderQueryService merchantQuery;
    private final MerchantOrderQueryMapper orderMapper;
    @Autowired private com.mall4j.cloud.order.mapper.OrderMapper orderWriteMapper;
    @Autowired private MarketingRefundOutboxService marketingRefundOutbox;
    @Autowired private org.springframework.context.ApplicationEventPublisher refundWakeups;
    private final ConsumerOrderQueryMapper consumerOrderMapper;
    private final CheckoutMapper checkoutMapper;
    private final OrderShippingMapper shippingMapper;
    private final AftersaleMapper aftersaleMapper;
    private final ConsumerAftersaleService projectionService;
    private final ShopDetailFeignClient shopDetailClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public MerchantAftersaleService(MerchantOrderQueryService merchantQuery, MerchantOrderQueryMapper orderMapper,
                                    ConsumerOrderQueryMapper consumerOrderMapper, CheckoutMapper checkoutMapper,
                                    OrderShippingMapper shippingMapper, AftersaleMapper aftersaleMapper,
                                    ConsumerAftersaleService projectionService, ShopDetailFeignClient shopDetailClient,
                                    ObjectMapper objectMapper) {
        this(merchantQuery,orderMapper,consumerOrderMapper,checkoutMapper,shippingMapper,aftersaleMapper,
                projectionService,shopDetailClient,objectMapper,Clock.systemUTC());
    }

    MerchantAftersaleService(MerchantOrderQueryService merchantQuery, MerchantOrderQueryMapper orderMapper,
                             ConsumerOrderQueryMapper consumerOrderMapper, CheckoutMapper checkoutMapper,
                             OrderShippingMapper shippingMapper, AftersaleMapper aftersaleMapper,
                             ConsumerAftersaleService projectionService, ShopDetailFeignClient shopDetailClient,
                             ObjectMapper objectMapper, Clock clock) {
        this.merchantQuery=merchantQuery;this.orderMapper=orderMapper;this.consumerOrderMapper=consumerOrderMapper;
        this.checkoutMapper=checkoutMapper;this.shippingMapper=shippingMapper;this.aftersaleMapper=aftersaleMapper;
        this.projectionService=projectionService;this.shopDetailClient=shopDetailClient;this.objectMapper=objectMapper;
        this.clock=clock;
    }

    @Transactional(readOnly=true)
    public AftersalePageVO page(UserInfoInTokenBO identity,Integer pageNum,Integer pageSize,String keyword,String status){
        long shopId=merchantQuery.requireMerchantShop(identity);int page=pageNum==null?1:pageNum,size=pageSize==null?20:pageSize;
        if(page<1||page>500)throw field("pageNum","页码范围为1至500");
        if(size<1||size>100)throw field("pageSize","每页数量范围为1至100");
        if(keyword!=null&&(keyword.codePointCount(0,keyword.length())>100||keyword.chars().anyMatch(Character::isISOControl)))throw field("keyword","关键词最多100字符且不能包含控制字符");
        if(status!=null&&!STATUSES.contains(status))throw field("status","售后状态无效");
        String normalized=keyword==null||keyword.isBlank()?null:keyword.trim();
        List<AftersaleEntity> rows=aftersaleMapper.pageMerchant(shopId,status,normalized,(long)(page-1)*size,size);
        List<AftersaleVO> list=rows==null?List.of():rows.stream().map(row->merchantView(row.getAftersaleId(),shopId,identity)).toList();
        long total=aftersaleMapper.countMerchant(shopId,normalized,status);AftersalePageVO result=new AftersalePageVO();
        result.setList(list);result.setTotal(total);result.setPages(total==0?0:(total+size-1)/size);result.setPageNum(page);result.setPageSize(size);return result;
    }

    @Transactional(readOnly=true)
    public AftersaleVO detail(UserInfoInTokenBO identity,String rawId){long shop=merchantQuery.requireMerchantShop(identity);return merchantView(parseId(rawId,"aftersaleId"),shop,identity);}

    @Transactional(rollbackFor=Exception.class, isolation=Isolation.READ_COMMITTED)
    public AftersaleVO review(UserInfoInTokenBO identity,String rawId,ReviewDecisionInput input,String idempotencyKey){
        long shop=merchantQuery.requireMerchantShop(identity),afterId=parseId(rawId,"aftersaleId");validateReview(input,idempotencyKey);
        String path="/mall4cloud_order/m/aftersales/"+afterId+"/review";
        CheckoutOrderOperation operation=begin(identity.getUserId(),path,idempotencyKey,digest(input.getVersion()+"\n"+input.getDecision()+"\n"+input.getReason()));
        if("COMPLETED".equals(operation.getStatus()))return restore(operation.getResultJson(),afterId,shop,identity);
        AftersaleEntity after=lockMerchantAfterOrder(afterId,shop);
        if(!Objects.equals(after.getVersion(),input.getVersion()))throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(!"PENDING_REVIEW".equals(after.getStatus()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        Instant now=Instant.now(clock);
        if(after.getReviewDeadline()==null||!now.isBefore(after.getReviewDeadline().toInstant())){
            if(aftersaleMapper.moveOverdueToPlatform(afterId,Date.from(now))!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
            addEvent(afterId,"REVIEW_DEADLINE_EXPIRED","审核超时，已转平台处理","商家未在48小时内完成审核","SYSTEM");
        }else if("REJECT".equals(input.getDecision())&&requiresPolicyEvidenceEscalation(after,shop,now)){
            if(aftersaleMapper.changeStatus(afterId,shop,input.getVersion(),"PENDING_REVIEW","PLATFORM_PENDING",null,null,null)!=1)
                throw ApiV1Exception.rejected("VERSION_CONFLICT");
            addEvent(afterId,"SEVEN_DAY_POLICY_EVIDENCE_UNAVAILABLE","转平台核验七天政策","订单缺少成交时保存的七天无理由政策证据，系统未自动判断或退款","SYSTEM");
        }else if("REJECT".equals(input.getDecision())){
            if(aftersaleMapper.changeStatus(afterId,shop,input.getVersion(),"PENDING_REVIEW","REJECTED",input.getReason(),null,null)!=1)
                throw ApiV1Exception.rejected("VERSION_CONFLICT");
            int reserved=aftersaleMapper.countReserved(afterId,after.getUserId());
            if(aftersaleMapper.releaseReservations(afterId,after.getUserId())!=reserved)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            addEvent(afterId,"MERCHANT_REJECTED","商家驳回售后申请",input.getReason(),"MERCHANT");
        }else if("RETURN_REFUND".equals(after.getType())){
            ShopReturnAddressVO address=loadReturnAddress(shop);
            AftersaleVO.ReturnAddress snapshot=new AftersaleVO.ReturnAddress(Long.toString(address.getAddrId()),address.getVersion(),
                    address.getConsignee(),address.getMobile(),address.getProvinceId(),address.getCityId(),address.getAreaId(),
                    address.getProvince(),address.getCity(),address.getArea(),address.getAddr(),0,address.getPostCode(),null);
            try{if(aftersaleMapper.insertReturnSnapshot(afterId,objectMapper.writeValueAsString(snapshot))!=1)throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");}
            catch(ApiV1Exception e){throw e;}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
            if(aftersaleMapper.changeStatus(afterId,shop,input.getVersion(),"PENDING_REVIEW","WAIT_RETURN",null,null,null)!=1)
                throw ApiV1Exception.rejected("VERSION_CONFLICT");
            addEvent(afterId,"RETURN_APPROVED","商家同意退货退款","退货地址已固定为本次售后快照","MERCHANT");
        }else{
            AftersaleRefundAuthorization authorization=createAuthorization(after,shop,input.getVersion()+1);
            if(aftersaleMapper.changeStatus(afterId,shop,input.getVersion(),"PENDING_REVIEW","REFUNDING",null,null,authorization.getAuthorizationId())!=1)
                throw ApiV1Exception.rejected("VERSION_CONFLICT");
            AftersaleRefundOutbox outbox=new AftersaleRefundOutbox();outbox.setAuthorizationId(authorization.getAuthorizationId());outbox.setBusinessKey(authorization.getBusinessKey());
            if(aftersaleMapper.insertRefundOutbox(outbox)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            addEvent(afterId,"REFUND_AUTHORIZED","商家同意退款","退款意图已持久化，等待支付服务处理","MERCHANT");
        }
        AftersaleVO result=projectionService.merchantProjection(afterId,shop,identity);complete(identity.getUserId(),path,idempotencyKey,result);return result;
    }

    @GlobalTransactional(name = "morrow-merchant-aftersale-inspection", rollbackFor = Exception.class)
    @Transactional(rollbackFor=Exception.class, isolation=Isolation.READ_COMMITTED)
    public AftersaleVO inspect(UserInfoInTokenBO identity,String rawId,ReturnInspectionInput input,String idempotencyKey){
        long shop=merchantQuery.requireMerchantShop(identity),afterId=parseId(rawId,"aftersaleId");validateInspection(input,idempotencyKey);
        String globalXid=RootContext.getXID();
        if(globalXid==null||globalXid.isBlank())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        String path="/mall4cloud_order/m/aftersales/"+afterId+"/inspect";
        CheckoutOrderOperation operation=begin(identity.getUserId(),path,idempotencyKey,digest(objectMapper.valueToTree(input).toString()));
        if("COMPLETED".equals(operation.getStatus()))return restore(operation.getResultJson(),afterId,shop,identity);
        AftersaleEntity after=lockMerchantAfterOrder(afterId,shop);
        if(!Objects.equals(after.getVersion(),input.getVersion()))throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(!"RETURN_REFUND".equals(after.getType())||!"RETURNING".equals(after.getStatus()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        if(!Boolean.TRUE.equals(input.getReceived()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        List<AftersaleItemEntity> requested=aftersaleMapper.listMerchantItems(List.of(afterId),shop);
        validateInspectionLines(input,requested);
        List<com.mall4j.cloud.api.biz.vo.FileReferenceVO> evidence=projectionService.claimInspectionEvidence(identity,afterId,input.getEvidenceFileIds());
        List<String> evidenceIds=input.getEvidenceFileIds()==null?List.of():List.copyOf(input.getEvidenceFileIds());
        List<Map<String,Object>> evidenceMetadata=evidence.stream().map(file->Map.<String,Object>of(
                "fileId",Long.toString(file.getFileId()),"contentType",file.getContentType(),"size",file.getSize())).toList();
        String inspectionJson;
        try{inspectionJson=objectMapper.writeValueAsString(Map.of("received",input.getReceived(),"resellable",input.getResellable(),"receivedQuantities",input.getReceivedQuantities(),"evidenceFileIds",evidenceIds,"evidenceMetadata",evidenceMetadata,"operatorUserId",identity.getUserId(),"shopId",shop,"remark",input.getRemark()==null?"":input.getRemark()));}
        catch(Exception ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        if(aftersaleMapper.inspectReturn(afterId,shop,input.getVersion(),true,Boolean.TRUE.equals(input.getResellable()),inspectionJson)!=1)
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        AftersaleRefundAuthorization authorization=createAuthorization(after,shop,input.getVersion()+1);
        if(aftersaleMapper.changeStatus(afterId,shop,input.getVersion(),"RETURNING","REFUNDING",null,null,authorization.getAuthorizationId())!=1)
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        AftersaleRefundOutbox outbox=new AftersaleRefundOutbox();outbox.setAuthorizationId(authorization.getAuthorizationId());outbox.setBusinessKey(authorization.getBusinessKey());
        outbox.setStatus("PENDING_GLOBAL");outbox.setGlobalXid(globalXid);
        if(aftersaleMapper.insertRefundOutbox(outbox)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        addEvent(afterId,"RETURN_INSPECTED","商家已完成退货验货","确认收到后已进入退款处理；可再售数量按明细记录","MERCHANT");
        AftersaleVO result=projectionService.merchantProjection(afterId,shop,identity);complete(identity.getUserId(),path,idempotencyKey,result);
        activateRefundOutboxAfterGlobalCommit(authorization.getAuthorizationId(),globalXid);
        return result;
    }

    @Transactional(readOnly=true)
    public AftersaleRefundAuthorizationVO authorization(AftersaleRefundAuthorizationQueryDTO query){
        if(query==null||query.businessKey()==null||query.authorizationId()==null)throw ApiV1Exception.rejected("NOT_FOUND");
        AftersaleRefundAuthorization auth=aftersaleMapper.getRefundAuthorization(query.businessKey(),query.authorizationId());
        if(auth==null||!Objects.equals(auth.getBusinessKey(),query.businessKey())||!Objects.equals(auth.getAuthorizationId(),query.authorizationId()))throw ApiV1Exception.rejected("NOT_FOUND");
        try{
            List<AftersaleRefundAuthorizationVO.Line> lines=objectMapper.readValue(auth.getItemsJson(),new TypeReference<>(){});
            Map<String,Object> source=objectMapper.readValue(auth.getSourceSnapshotJson(),new TypeReference<>(){});
            boolean complete=Boolean.TRUE.equals(source.get("financialSnapshotComplete"));
            boolean pureCash=Boolean.TRUE.equals(source.get("pureCashOnly"));
            return new AftersaleRefundAuthorizationVO(auth.getAuthorizationId(),auth.getBusinessKey(),"APPROVED",Long.toString(auth.getAftersaleId()),
                    auth.getApprovalVersion().longValue(),auth.getUserId(),auth.getShopId(),auth.getOrderId(),auth.getPaymentGroupId(),auth.getPaymentAttemptId(),
                    auth.getOrderPayableFee(),lines,auth.getRefundFreightFee(),auth.getAmountFee(),auth.getCurrency(),complete,pureCash,auth.getAuthorizedAt().toInstant(),Boolean.TRUE.equals(source.get("marketingRefundSupported")));
        }catch(Exception ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    }

    @Transactional(readOnly=true)
    public boolean authorizeInspectionFileContext(AftersaleFileContextRequest request) {
        if (request == null || request.getOperatorSysType() == null || request.getOperatorSysType() != 1
                || request.getOperatorUserId() == null || request.getOperatorUserId() <= 0
                || request.getOperatorTenantId() == null || request.getOperatorTenantId() <= 0
                || request.getAction() == null || !Set.of("UPLOAD", "CLAIM", "READ", "OWNED_READ").contains(request.getAction()))
            throw ApiV1Exception.rejected("FORBIDDEN");
        UserInfoInTokenBO operator = new UserInfoInTokenBO();
        operator.setSysType(request.getOperatorSysType()); operator.setUserId(request.getOperatorUserId());
        operator.setTenantId(request.getOperatorTenantId());
        long shopId = merchantQuery.requireMerchantShop(operator);
        long aftersaleId = parseId(request.getAftersaleId(), "aftersaleId");
        AftersaleEntity after = aftersaleMapper.getMerchant(aftersaleId, shopId);
        if (after == null || !"RETURN_REFUND".equals(after.getType())) throw ApiV1Exception.rejected("NOT_FOUND");
        if ("UPLOAD".equals(request.getAction()) || "CLAIM".equals(request.getAction())) {
            if (!"RETURNING".equals(after.getStatus())) throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
            if (request.getFileId() != null) throw field("fileId", "上传或认领上下文不接受文件ID");
            return true;
        }
        long fileId = parseId(request.getFileId(), "fileId");
        // An uploader can poll/complete an owned asset before inspection, then recover
        // its metadata after inspection only if the committed record actually uses it.
        // Biz separately enforces uploader identity; new uploads and claims stay gated.
        if ("OWNED_READ".equals(request.getAction()) && "RETURNING".equals(after.getStatus())) return true;
        AftersaleReturnEntity returnRow = aftersaleMapper.getReturnInfo(aftersaleId);
        if (returnRow == null || returnRow.getInspectionJson() == null) throw ApiV1Exception.rejected("NOT_FOUND");
        try {
            var ids = objectMapper.readTree(returnRow.getInspectionJson()).path("evidenceFileIds");
            if (!ids.isArray()) throw ApiV1Exception.rejected("NOT_FOUND");
            for (var id : ids) if (Long.toString(fileId).equals(id.asText())) return true;
            throw ApiV1Exception.rejected("NOT_FOUND");
        } catch (ApiV1Exception ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    @Transactional(readOnly=true)
    public AftersaleRestockAuthorizationVO restockAuthorization(String businessId){
        if(blank(businessId,100))throw ApiV1Exception.rejected("NOT_FOUND");
        AftersaleRestockOutbox row=aftersaleMapper.getApprovedRestock(businessId);
        if(row==null)throw ApiV1Exception.rejected("NOT_FOUND");
        return new AftersaleRestockAuthorizationVO(row.getBusinessId(),row.getAftersaleId(),row.getOrderItemId(),
                row.getShopId(),row.getSkuId(),row.getQuantity(),"APPROVED");
    }

    @Transactional(rollbackFor=Exception.class, isolation=Isolation.READ_COMMITTED)
    public boolean receiveRefundResult(RefundResultEventDTO input){
        if(input==null||blank(input.eventId(),128)||blank(input.authorizationId(),36)||blank(input.businessKey(),100)
                ||blank(input.refundId(),64)||input.amountFee()==null||input.amountFee()<=0||input.currency()==null
                ||input.version()==null||input.version()<=0||input.occurredAt()==null||input.status()==null
                ||!Set.of("PROCESSING","SUCCEEDED","FAILED","UNKNOWN").contains(input.status()))
            throw field("body","退款结果事件字段无效");
        AftersaleRefundAuthorization auth=aftersaleMapper.getRefundAuthorization(input.businessKey(),input.authorizationId());
        if(auth==null||!Objects.equals(auth.getBusinessKey(),input.businessKey())||!Objects.equals(auth.getAuthorizationId(),input.authorizationId())
                ||!Objects.equals(auth.getAmountFee(),input.amountFee())||!Objects.equals(auth.getCurrency(),input.currency()))
            throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        // Serialize result versions on the aftersale row. Payment may deliver durable events out
        // of order; an older processing/failure event must never overwrite a newer success.
        lockOrder(auth.getOrderId());
        AftersaleEntity after=aftersaleMapper.lockMerchant(auth.getAftersaleId(),auth.getShopId());
        if(after==null||!Objects.equals(after.getRefundAuthorizationId(),auth.getAuthorizationId()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        if(after.getRefundId()!=null&&!Objects.equals(after.getRefundId(),input.refundId()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        AftersaleRefundResultEvent old=aftersaleMapper.getRefundResultEvent(input.eventId());
        if(old!=null){
            if(!sameResult(old,input))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            if("SUCCEEDED".equals(input.status()) && "COMPLETED".equals(after.getStatus())
                    && "RETURN_REFUND".equals(after.getType()))
                closeFullyRefundedOrder(after);
            return true;
        }
        AftersaleRefundResultEvent event=new AftersaleRefundResultEvent();event.setEventId(input.eventId());event.setAuthorizationId(input.authorizationId());event.setRefundId(input.refundId());event.setStatus(input.status());event.setEventVersion(input.version());event.setAmountFee(input.amountFee());event.setCurrency(input.currency());event.setOccurredAt(Date.from(input.occurredAt()));
        AftersaleRefundResultEvent latest=aftersaleMapper.getLatestRefundResultEvent(auth.getAuthorizationId());
        if(latest!=null&&latest.getEventVersion()!=null){
            if(!Objects.equals(latest.getRefundId(),input.refundId()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
            if(input.version()<latest.getEventVersion()){persistResultEvent(event,input);return true;}
            if(input.version().equals(latest.getEventVersion()))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        }
        if(!persistResultEvent(event,input))return true;
        if("COMPLETED".equals(after.getStatus())){
            if(!Objects.equals(after.getRefundId(),input.refundId())||!"SUCCEEDED".equals(input.status()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
            if("RETURN_REFUND".equals(after.getType()))closeFullyRefundedOrder(after);
            return true;
        }
        if(!"REFUNDING".equals(after.getStatus()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        if("SUCCEEDED".equals(input.status())){
            completeSuccessfulRefund(after,auth,input.refundId(),false);
        }else{
            if(aftersaleMapper.countHeldRefundLedger(after.getAftersaleId())<1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            aftersaleMapper.setRefundLedgerOutcome(after.getAftersaleId(),"UNKNOWN");
            if(aftersaleMapper.updateRefundOutcome(after.getAftersaleId(),auth.getAuthorizationId(),"REFUNDING",input.refundId())!=1)
                throw ApiV1Exception.rejected("VERSION_CONFLICT");
            if("FAILED".equals(input.status()))
                addEvent(after.getAftersaleId(),"REFUND_RESULT_FAILED","退款渠道明确失败","保留退款额度并等待同一退款单的受控查证或重试","SYSTEM");
            else addEvent(after.getAftersaleId(),"REFUND_RESULT_PENDING","退款结果尚未确认","退款意图保持占用；支付服务继续查证或恢复","SYSTEM");
        }
        aftersaleMapper.updateRefundOutbox(auth.getAuthorizationId(),"SENT",null);
        return true;
    }

    /** Publish only the payment service's durable reference; financial state still comes from its result event. */
    @Transactional(propagation=Propagation.REQUIRES_NEW, isolation=Isolation.READ_COMMITTED, rollbackFor=Exception.class)
    public void recordRefundReference(String businessKey,String authorizationId,String refundId){
        if(refundId==null||!refundId.matches("[1-9][0-9]{0,18}"))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        var auth=aftersaleMapper.getRefundAuthorization(businessKey,authorizationId);
        if(auth==null||!Objects.equals(auth.getBusinessKey(),businessKey)||!Objects.equals(auth.getAuthorizationId(),authorizationId))
            throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        lockOrder(auth.getOrderId());
        var after=aftersaleMapper.lockMerchant(auth.getAftersaleId(),auth.getShopId());
        if(after==null||!Objects.equals(after.getRefundAuthorizationId(),authorizationId))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        if(after.getRefundId()!=null){
            if(!Objects.equals(after.getRefundId(),refundId))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
            return;
        }
        if(!"REFUNDING".equals(after.getStatus())||aftersaleMapper.updateRefundOutcome(after.getAftersaleId(),authorizationId,"REFUNDING",refundId)!=1)
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
    }

    /** Zero cash is an internal rights settlement, never a fabricated provider payment/refund. */
    @Transactional(rollbackFor=Exception.class)
    public void approveExchangeCancellation(long aftersale,long user){
        approveUnshippedCancellation(aftersale,user,true);
    }
    @Transactional(rollbackFor=Exception.class)
    public void approveUnshippedCancellation(long aftersale,long user){
        approveUnshippedCancellation(aftersale,user,false);
    }
    private void approveUnshippedCancellation(long aftersale,long user,boolean exchangeOnly){
        if(com.mall4j.cloud.common.security.BusinessAccess.consumer()!=user || !RootContext.inGlobalTransaction())throw ApiV1Exception.rejected("FORBIDDEN");
        var visible=aftersaleMapper.getOwned(aftersale,user);if(visible==null)throw ApiV1Exception.rejected("NOT_FOUND");lockOrder(visible.getOrderId());var after=aftersaleMapper.lockMerchant(aftersale,visible.getShopId());
        if(after==null || !"PENDING_REVIEW".equals(after.getStatus()) || !"REFUND_ONLY".equals(after.getType()) || !Objects.equals(after.getUserId(),user))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        String scope=exchangeOnly?"SELECT COUNT(*) FROM morrow_exchange_order x JOIN `order` o ON o.order_id=x.order_id WHERE x.order_id=? AND x.user_id=? AND o.order_type='POINT_EXCHANGE' AND o.status=2 AND o.is_payed=1 AND o.total=0":"SELECT COUNT(*) FROM `order` WHERE order_id=? AND user_id=? AND status=2 AND is_payed=1";
        long owned=exchangeJdbc.queryForObject(scope,Long.class,after.getOrderId(),user);
        if(owned!=1 || shippingMapper.getShipment(after.getOrderId(),after.getShopId())!=null || !aftersaleMapper.isFullUnshippedRefund(aftersale))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        var auth=createAuthorization(after,after.getShopId(),after.getVersion()+1);if(exchangeOnly && auth.getAmountFee()!=0)throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        if(aftersaleMapper.changeStatus(aftersale,after.getShopId(),after.getVersion(),"PENDING_REVIEW","REFUNDING",null,null,auth.getAuthorizationId())!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        var outbox=new AftersaleRefundOutbox();outbox.setAuthorizationId(auth.getAuthorizationId());outbox.setBusinessKey(auth.getBusinessKey());outbox.setStatus("PENDING_GLOBAL");outbox.setGlobalXid(RootContext.getXID());if(aftersaleMapper.insertRefundOutbox(outbox)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        addEvent(aftersale,exchangeOnly?"EXCHANGE_CANCEL_APPROVED":"PAID_CANCEL_APPROVED","未发货取消已受理","校验完整订单数量后进入原退款、权益和回库流程","CONSUMER");activateRefundOutboxAfterGlobalCommit(auth.getAuthorizationId(),RootContext.getXID());
    }
    /** Zero cash is an internal rights settlement, never a fabricated provider payment/refund. */
    @Transactional(rollbackFor=Exception.class)
    public boolean settleZeroRefund(String businessKey,String authorizationId){
        var auth=aftersaleMapper.getRefundAuthorization(businessKey,authorizationId);
        if(auth==null || auth.getAmountFee()==null || auth.getAmountFee()!=0 || auth.getRefundGoodsFee()!=0 || auth.getRefundFreightFee()!=0 || !"CNY".equals(auth.getCurrency()))throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        lockOrder(auth.getOrderId());var after=aftersaleMapper.lockMerchant(auth.getAftersaleId(),auth.getShopId());
        if(after==null || !Objects.equals(after.getRefundAuthorizationId(),authorizationId))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        String refundId="zero-"+authorizationId;
        if("COMPLETED".equals(after.getStatus())){if(!refundId.equals(after.getRefundId()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");return true;}
        if(!"REFUNDING".equals(after.getStatus()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        var group=checkoutMapper.getPaymentGroupByOrder(auth.getOrderId(),auth.getUserId());
        if(group==null || !"PAID".equals(group.getStatus()) || !Objects.equals(group.getPaymentGroupId(),auth.getPaymentGroupId()) || !Objects.equals(group.getSettlementAttemptId(),auth.getPaymentAttemptId()))throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        var allocations=checkoutMapper.getOrderItemSettlementSnapshots(auth.getOrderId(),auth.getUserId());
        var items=aftersaleMapper.listMerchantItems(List.of(auth.getAftersaleId()),auth.getShopId());
        if(items==null || items.isEmpty() || allocations==null)throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        for(var item:items){var matches=allocations.stream().filter(line->Objects.equals(line.getOrderItemId(),item.getOrderItemId())).toList();if(matches.size()!=1 || matches.get(0).getPaidGoodsFee()!=0 || item.getRefundGoodsFee()!=0)throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");}
        completeSuccessfulRefund(after,auth,refundId,true);return true;
    }
    private void completeSuccessfulRefund(AftersaleEntity after,AftersaleRefundAuthorization auth,String refundId,boolean zero){
        if(aftersaleMapper.updateRefundOutcome(after.getAftersaleId(),auth.getAuthorizationId(),"COMPLETED",refundId)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(aftersaleMapper.countHeldRefundLedger(after.getAftersaleId())<1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");aftersaleMapper.setRefundLedgerOutcome(after.getAftersaleId(),"SUCCEEDED");
        if(marketingRefundOutbox!=null)marketingRefundOutbox.enqueue(auth,refundId);
        createRestockOutbox(after);closeFullyRefundedOrder(after);
        addEvent(after.getAftersaleId(),zero?"ZERO_RIGHTS_SETTLED":"REFUND_SUCCEEDED",zero?"零现金售后已结算":"退款已确认成功",zero?"本次现金退款为0；权益与可回库数量已进入原补偿流程":"支付服务已返回可信成功结果","SYSTEM");
    }

    private boolean sameResult(AftersaleRefundResultEvent old,RefundResultEventDTO input){
        return Objects.equals(old.getAuthorizationId(),input.authorizationId())&&Objects.equals(old.getRefundId(),input.refundId())
                &&Objects.equals(old.getStatus(),input.status())&&Objects.equals(old.getEventVersion(),input.version())
                &&Objects.equals(old.getAmountFee(),input.amountFee())&&Objects.equals(old.getCurrency(),input.currency())
                &&Objects.equals(old.getOccurredAt(),Date.from(input.occurredAt()));
    }

    private boolean persistResultEvent(AftersaleRefundResultEvent event,RefundResultEventDTO input){
        if(aftersaleMapper.insertRefundResultEvent(event)==1)return true;
        AftersaleRefundResultEvent raced=aftersaleMapper.getRefundResultEvent(input.eventId());
        if(raced==null||!sameResult(raced,input))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        return false;
    }

    AftersaleRefundAuthorization createAuthorization(AftersaleEntity after,long shop,int approvalVersion){
        Order order=orderMapper.selectOrder(after.getOrderId(),shop);
        if(order==null||!Objects.equals(order.getUserId(),after.getUserId()))throw ApiV1Exception.rejected("NOT_FOUND");
        lockOrder(order.getOrderId());
        boolean shipped=shippingMapper.getShipment(order.getOrderId(),shop)!=null;
        if(Objects.equals(order.getStatus(),OrderStatus.PADYED.value())){
            if(shipped||!aftersaleMapper.isFullUnshippedRefund(after.getAftersaleId()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        }else if(!(Objects.equals(order.getStatus(),OrderStatus.CONSIGNMENT.value())||Objects.equals(order.getStatus(),OrderStatus.SUCCESS.value()))||!shipped){
            throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        }
        if("RETURN_REFUND".equals(after.getType())){
            AftersaleReturnEntity ret=aftersaleMapper.getReturnInfo(after.getAftersaleId());
            if(ret==null||ret.getInspectionReceived()==null||!ret.getInspectionReceived())throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        }
        CheckoutPaymentGroupVO group=checkoutMapper.getPaymentGroupByOrder(order.getOrderId(),after.getUserId());
        OrderSettlementSnapshot snapshot=checkoutMapper.getOrderSettlementSnapshot(order.getOrderId(),after.getUserId());
        if(group==null||!"PAID".equals(group.getStatus())||group.getSettlementAttemptId()==null||group.getOrderPayableFee()==null
                ||snapshot==null||!OrderSettlementSources.trusted(snapshot.getSource())||snapshot.getPayableFee()==null
                ||!Objects.equals(group.getOrderPayableFee(),snapshot.getPayableFee())||snapshot.getPointsFee()==null||snapshot.getDiscountFee()==null)
            throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        boolean marketing=marketingRefundOutbox!=null&&marketingRefundOutbox.hasPaidMarketing(after.getUserId(),group.getPaymentGroupId());
        if(snapshot.getPointsFee()!=0||snapshot.getDiscountFee()!=0||marketing){
            if(marketingRefundOutbox==null)throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
            marketingRefundOutbox.requireRefundSnapshot(after.getUserId(),group.getPaymentGroupId(),order.getOrderId(),snapshot.getQuoteId());
            marketing=true;
        }
        List<AftersaleItemEntity> items=aftersaleMapper.listMerchantItems(List.of(after.getAftersaleId()),shop);
        if(items==null||items.isEmpty())throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        for(AftersaleItemEntity item:items)if(item==null||item.getOrderItemId()==null||item.getOrderItemId()<=0
                ||item.getQuantity()==null||item.getQuantity()<1||item.getRefundGoodsFee()==null||item.getRefundGoodsFee()<0)
            throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        var allocations=checkoutMapper.getOrderItemSettlementSnapshots(order.getOrderId(),after.getUserId());
        for(var item:items)if(item.getRefundGoodsFee()==0){if(allocations==null || allocations.stream().noneMatch(line->Objects.equals(line.getOrderItemId(),item.getOrderItemId()) && Long.valueOf(0).equals(line.getPaidGoodsFee())))throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");}
        final long goods;
        try{goods=items.stream().mapToLong(AftersaleItemEntity::getRefundGoodsFee).reduce(0L,Math::addExact);}
        catch(ArithmeticException ex){throw ApiV1Exception.rejected("REFUND_EXCEEDS_PAID");}
        if(after.getRefundGoodsFee()==null||goods!=after.getRefundGoodsFee()||after.getRefundFreightFee()==null||after.getRefundFreightFee()<0)
            throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        final long amount;
        try{amount=Math.addExact(goods,after.getRefundFreightFee());}catch(ArithmeticException ex){throw ApiV1Exception.rejected("REFUND_EXCEEDS_PAID");}
        if(amount<0||amount>group.getOrderPayableFee())throw ApiV1Exception.rejected("REFUND_EXCEEDS_PAID");
        List<Map<String,Object>> lines=new ArrayList<>();for(AftersaleItemEntity item:items){Map<String,Object> line=new HashMap<>();line.put("orderItemId",item.getOrderItemId());line.put("quantity",item.getQuantity());line.put("amountFee",item.getRefundGoodsFee());lines.add(line);}
        Map<String,Object> source=new HashMap<>();source.put("quoteId",snapshot.getQuoteId());source.put("source",snapshot.getSource());source.put("goodsFee",snapshot.getGoodsFee());source.put("discountFee",snapshot.getDiscountFee());source.put("pointsFee",snapshot.getPointsFee());source.put("freightFee",snapshot.getFreightFee());source.put("payableFee",snapshot.getPayableFee());source.put("financialSnapshotComplete",true);source.put("pureCashOnly",!marketing);source.put("marketingRefundSupported",marketing);
        AftersaleRefundAuthorization auth=new AftersaleRefundAuthorization();auth.setAuthorizationId(UUID.randomUUID().toString());auth.setBusinessKey("aftersale:"+after.getAftersaleId());auth.setAftersaleId(after.getAftersaleId());auth.setApprovalVersion(approvalVersion);
        auth.setOrderId(order.getOrderId());auth.setUserId(after.getUserId());auth.setShopId(shop);auth.setPaymentGroupId(group.getPaymentGroupId());auth.setPaymentAttemptId(group.getSettlementAttemptId());
        auth.setOrderPayableFee(group.getOrderPayableFee());auth.setRefundGoodsFee(goods);auth.setRefundFreightFee(after.getRefundFreightFee());auth.setAmountFee(amount);auth.setCurrency("CNY");
        try{auth.setItemsJson(objectMapper.writeValueAsString(lines));auth.setSourceSnapshotJson(objectMapper.writeValueAsString(source));}
        catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        if(aftersaleMapper.insertRefundAuthorization(auth)!=1)throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");return auth;
    }

    private void createRestockOutbox(AftersaleEntity after){
        Order order=orderMapper.selectOrder(after.getOrderId(),after.getShopId());if(order==null)throw ApiV1Exception.rejected("NOT_FOUND");
        boolean unshipped=Objects.equals(order.getStatus(),OrderStatus.PADYED.value());boolean returned="RETURN_REFUND".equals(after.getType());
        if(!unshipped&&!returned)return;
        List<OrderItem> orderItems=consumerOrderMapper.selectOwnedOrderItems(List.of(order.getOrderId()),after.getUserId());
        Map<Long,OrderItem> byId=orderItems.stream().collect(Collectors.toMap(OrderItem::getOrderItemId,x->x));
        List<AftersaleItemEntity> requested=aftersaleMapper.listMerchantItems(List.of(after.getAftersaleId()),after.getShopId());
        Map<Long,Integer> quantities=new HashMap<>();
        if(unshipped){requested.forEach(line->quantities.put(line.getOrderItemId(),line.getQuantity()));}
        else{
            AftersaleReturnEntity ret=aftersaleMapper.getReturnInfo(after.getAftersaleId());
            try{Map<String,Object> inspect=objectMapper.readValue(ret.getInspectionJson(),new TypeReference<>(){});
                List<Map<String,Object>> lines=(List<Map<String,Object>>)inspect.get("receivedQuantities");
                for(Map<String,Object> line:lines){Object q=line.get("resellableQuantity");int qty=q instanceof Number n?n.intValue():0;if(qty>0)quantities.put(Long.parseLong(line.get("orderItemId").toString()),qty);}
            }catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        }
        List<AftersaleRestockOutbox> outbox=new ArrayList<>();
        for(Map.Entry<Long,Integer> entry:quantities.entrySet()){
            OrderItem item=byId.get(entry.getKey());if(item==null||item.getSkuId()==null||entry.getValue()==null||entry.getValue()<=0)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            AftersaleRestockOutbox row=new AftersaleRestockOutbox();row.setBusinessId("aftersale:"+after.getAftersaleId()+":restock:"+entry.getKey());row.setAftersaleId(after.getAftersaleId());row.setOrderItemId(entry.getKey());row.setShopId(after.getShopId());row.setSkuId(item.getSkuId());row.setQuantity(entry.getValue());row.setReason(unshipped?"未发货退款成功回补":"退货验收可再售回补");outbox.add(row);
        }
        if(!outbox.isEmpty()&&aftersaleMapper.insertRestockOutbox(outbox)!=outbox.size())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
    }

    private void closeFullyRefundedOrder(AftersaleEntity after){
        Order order=orderMapper.selectOrder(after.getOrderId(),after.getShopId());if(order==null)throw ApiV1Exception.rejected("NOT_FOUND");
        if(Objects.equals(order.getStatus(),OrderStatus.PADYED.value())){
            if(!aftersaleMapper.isFullUnshippedRefund(after.getAftersaleId()))throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
            if(orderWriteMapper.closePaidUnshippedAtVersion(order.getOrderId(),after.getUserId(),order.getVersion())!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
            consumerMessages.order(order.getOrderId(),"CANCELLED");
        }else if("RETURN_REFUND".equals(after.getType())
                && (Objects.equals(order.getStatus(),OrderStatus.CONSIGNMENT.value())
                    || Objects.equals(order.getStatus(),OrderStatus.SUCCESS.value()))
                && Objects.equals(order.getUserId(),after.getUserId())
                && Objects.equals(order.getIsPayed(),1)){
            // Every returned line and its successful cash evidence is checked by the
            // conditional update. Partial returns and shipped REFUND_ONLY stay open.
            // Replay may repair this terminal fact, but never enqueues money/rights/stock again.
            if(aftersaleMapper.closeFullyReturnedPaidOrder(order.getOrderId(),after.getUserId(),
                    after.getShopId(),order.getVersion())==1)
                consumerMessages.order(order.getOrderId(),"CANCELLED");
        }
    }

    private ShopReturnAddressVO loadReturnAddress(long shop){
        try{ServerResponseEntity<ShopReturnAddressVO> response=shopDetailClient.getReturnAddressByShopId(shop);ShopReturnAddressVO a=response==null||!response.isSuccess()?null:response.getData();
            if(a==null||!Objects.equals(a.getShopId(),shop)||a.getAddrId()==null||a.getAddrId()<=0||a.getVersion()==null)throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");return a;
        }catch(ApiV1Exception e){throw e;}catch(RuntimeException e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    }
    private boolean requiresPolicyEvidenceEscalation(AftersaleEntity after,long shop,Instant now){
        if(!"RETURN_REFUND".equals(after.getType())||(!"CHANGE_MIND".equals(after.getReasonCode())&& !"SIZE".equals(after.getReasonCode())))return false;
        Order order=orderMapper.selectOrder(after.getOrderId(),shop);
        if(order==null)throw ApiV1Exception.rejected("NOT_FOUND");
        if(Objects.equals(order.getStatus(),OrderStatus.CONSIGNMENT.value()))
            return shippingMapper.getShipment(order.getOrderId(),shop)!=null;
        if(!Objects.equals(order.getStatus(),OrderStatus.SUCCESS.value()))return false;
        if(order.getFinallyTime()==null)return true;
        Instant deadline=order.getFinallyTime().toInstant().plusSeconds(168L*60*60);
        return !now.isAfter(deadline);
    }
    private AftersaleVO merchantView(long aftersaleId,long shopId,UserInfoInTokenBO identity){
        AftersaleVO result=projectionService.merchantProjection(aftersaleId,shopId,identity);
        // The shared Aftersale model's availableActions are consumer actions; merchants get action
        // permissions from their role and the status/version contract, never a consumer CANCEL action.
        result.setAvailableActions(List.of());
        return result;
    }
    private void validateInspectionLines(ReturnInspectionInput input,List<AftersaleItemEntity> requested){
        if(input.getReceivedQuantities()==null||requested==null||input.getReceivedQuantities().size()!=requested.size())throw field("receivedQuantities","必须逐项提交本次售后明细验收数量");
        Map<Long,AftersaleItemEntity> expected=requested.stream().collect(Collectors.toMap(AftersaleItemEntity::getOrderItemId,x->x));Set<Long> seen=new java.util.HashSet<>();boolean allResellable=true;
        for(int i=0;i<input.getReceivedQuantities().size();i++){ReturnInspectionInput.Line line=input.getReceivedQuantities().get(i);if(line==null||!line.getUnknownFields().isEmpty())throw field("receivedQuantities["+i+"]","验货行字段无效");
            long id=parseId(line.getOrderItemId(),"receivedQuantities["+i+"].orderItemId");AftersaleItemEntity item=expected.get(id);if(item==null||!seen.add(id))throw ApiV1Exception.rejected("NOT_FOUND");
            if(line.getQuantity()==null||!Objects.equals(line.getQuantity(),item.getQuantity())||line.getResellableQuantity()==null||line.getResellableQuantity()<0||line.getResellableQuantity()>line.getQuantity())throw ApiV1Exception.rejected("REFUND_QUANTITY_EXCEEDED");
            if(!Objects.equals(line.getResellableQuantity(),line.getQuantity()))allResellable=false;
        }
        if(!seen.equals(expected.keySet())||!Objects.equals(Boolean.TRUE.equals(input.getResellable()),allResellable))throw field("resellable","整体可再售标记须与逐行数量一致");
        if(input.getRemark()!=null&&(input.getRemark().codePointCount(0,input.getRemark().length())>500||input.getRemark().chars().anyMatch(Character::isISOControl)))throw field("remark","remark最多500字符且不能包含控制字符");
    }
    private void validateReview(ReviewDecisionInput r,String key){
        validateKey(key);if(r==null||r.getVersion()==null||r.getVersion()<1||r.getDecision()==null||!Set.of("APPROVE","REJECT").contains(r.getDecision()))throw field("body","审核决定、version必填");
        if(!r.getUnknownFields().isEmpty())throw field(r.getUnknownFields().get(0),"未知字段");
        if(r.getReason()!=null&&(r.getReason().codePointCount(0,r.getReason().length())>500||r.getReason().chars().anyMatch(Character::isISOControl)))throw field("reason","reason最多500字符且不能包含控制字符");
        if("REJECT".equals(r.getDecision())&&(r.getReason()==null||r.getReason().isBlank()))throw field("reason","驳回必须提供原因");
    }
    private void validateInspection(ReturnInspectionInput r,String key){
        validateKey(key);if(r==null||r.getVersion()==null||r.getVersion()<1||r.getReceived()==null||r.getResellable()==null)throw field("body","验货必须提供received、resellable和version");
        if(!r.getUnknownFields().isEmpty())throw field(r.getUnknownFields().get(0),"未知字段");
        if(r.getEvidenceFileIds()!=null&&r.getEvidenceFileIds().size()>9)throw field("evidenceFileIds","最多9个验货凭证");
        if(r.getEvidenceFileIds()!=null){Set<String> unique=new java.util.HashSet<>();for(int i=0;i<r.getEvidenceFileIds().size();i++){
            String value=r.getEvidenceFileIds().get(i);if(value==null)throw field("evidenceFileIds["+i+"]","文件ID必须为正十进制字符串");
            parseId(value,"evidenceFileIds["+i+"]");if(!unique.add(value))throw field("evidenceFileIds["+i+"]","文件ID不能重复");
        }}
    }
    private void lockOrder(long orderId){
        // Existing rows are locked directly. Avoid INSERT IGNORE's shared duplicate-key lock
        // before upgrading to an exclusive lock. The nonlocking existence check also avoids
        // taking a missing-key gap lock under REPEATABLE READ.
        if(aftersaleMapper.findFulfillmentGuard(orderId)==null) aftersaleMapper.insertFulfillmentGuard(orderId);
        if(!Objects.equals(aftersaleMapper.lockFulfillmentGuard(orderId),orderId))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
    }
    private AftersaleEntity lockMerchantAfterOrder(long aftersaleId,long shopId){
        AftersaleEntity reference=aftersaleMapper.getMerchant(aftersaleId,shopId);
        if(reference==null)throw ApiV1Exception.rejected("NOT_FOUND");
        // Shipping and application creation acquire this guard first. Preserve the same
        // order before locking an existing aftersale to avoid guard/aftersale deadlocks.
        lockOrder(reference.getOrderId());
        AftersaleEntity locked=aftersaleMapper.lockMerchant(aftersaleId,shopId);
        if(locked==null||!Objects.equals(locked.getOrderId(),reference.getOrderId()))throw ApiV1Exception.rejected("NOT_FOUND");
        return locked;
    }
    private void addEvent(long id,String code,String title,String content,String actor){AftersaleEventEntity e=new AftersaleEventEntity();e.setAftersaleId(id);e.setCode(code);e.setTitle(title);e.setContent(content==null?"":content);e.setActorType(actor);if(aftersaleMapper.insertEvent(e)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");consumerMessages.aftersale(e.getEventId());}
    private CheckoutOrderOperation begin(long user,String path,String key,String hash){CheckoutOrderOperation op=new CheckoutOrderOperation();op.setUserId(user);op.setOperationPath(path);op.setIdempotencyKey(key);op.setRequestDigest(hash);try{checkoutMapper.insertOrderOperation(op);}catch(DuplicateKeyException ignored){}
        CheckoutOrderOperation saved=checkoutMapper.lockOrderOperation(user,path,key);if(saved==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");if(!MessageDigest.isEqual(saved.getRequestDigest().getBytes(StandardCharsets.US_ASCII),hash.getBytes(StandardCharsets.US_ASCII)))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");if(!Set.of("PROCESSING","COMPLETED").contains(saved.getStatus()))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return saved;}
    private void complete(long user,String path,String key,AftersaleVO result){try{if(checkoutMapper.completeOrderOperation(user,path,key,objectMapper.writeValueAsString(result))!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}catch(ApiV1Exception e){throw e;}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
    private AftersaleVO restore(String json,long afterId,long shop,UserInfoInTokenBO identity){try{objectMapper.readValue(json,AftersaleVO.class);return projectionService.merchantProjection(afterId,shop,identity);}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
    private void activateRefundOutboxAfterGlobalCommit(String authorizationId,String xid){
        try{
            TransactionHookManager.registerHook(new TransactionHookAdapter(){
                @Override public void afterCommit(){
                    String current=RootContext.unbind();
                    try{
                        if(aftersaleMapper.activateGlobalRefundOutbox(authorizationId,xid)==1 && refundWakeups!=null)
                            refundWakeups.publishEvent(new RefundOutboxReady());
                    }
                    catch(RuntimeException ex){logger.error("Could not activate committed aftersale refund outbox; recovery will retry. authorizationId={}",authorizationId);}
                    finally{if(current!=null&&!current.isBlank())RootContext.bind(current);}
                }
            });
        }catch(RuntimeException ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    }
    private void validateKey(String key){if(key==null||!IDEM.matcher(key).matches())throw field("Idempotency-Key","幂等键须为16至128位字母、数字、下划线或连字符");}
    private long parseId(String raw,String field){if(raw==null||!ID.matcher(raw).matches())throw field(field,"必须为正十进制Leaf ID字符串");try{return Long.parseLong(raw);}catch(NumberFormatException e){throw field(field,"超出Long范围");}}
    private boolean blank(String s,int max){return s==null||s.isBlank()||s.length()>max;}
    private String digest(String text){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private ApiV1Exception field(String field,String message){return ApiV1Exception.fieldError("VALIDATION_FAILED",field,message);}
}
