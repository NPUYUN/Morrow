package com.mall4j.cloud.multishop.feign;

import com.mall4j.cloud.api.multishop.dto.CouponClaimRequest;
import com.mall4j.cloud.api.multishop.dto.CouponMineRequest;
import com.mall4j.cloud.api.multishop.dto.CouponEligibilityRequest;
import com.mall4j.cloud.api.multishop.dto.CouponAdminRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponQuoteRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponReservationRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponSettlementRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponQueryRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponRefundRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponRefundQueryRequest;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.MarketingCouponService;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

/** Feign-insider only. Consumer identity is supplied by the authenticated user service, never by a browser route. */
@RestController
public class CouponFeignController implements CouponFeignClient {
    @Override public ServerResponseEntity<Map<String,Object>> replacementPreview(com.mall4j.cloud.api.multishop.dto.CouponReplacementPreviewRequest request){if(request==null||request.quote()==null)throw ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(coupons.replacementPreview(request.sourceGroupId(),request.quote()));}
    @Override public ServerResponseEntity<Map<String,Object>> replacementReserve(com.mall4j.cloud.api.multishop.dto.CouponReplacementReserveRequest request){if(request==null||request.reservation()==null)throw ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(coupons.replacementReserve(request.sourceGroupId(),request.reservation()));}
    @Override public ServerResponseEntity<Map<String,Object>> transferReservation(com.mall4j.cloud.api.multishop.dto.CouponReservationTransferRequest request) {
        if(request==null || request.userId()==null)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        return ServerResponseEntity.success(coupons.transferReservation(request.userId(),request.sourceGroupId(),request.targetGroupId(),request.requestDigest()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> eligibility(CouponEligibilityRequest request) {
        if (request == null || request.userId() == null || request.userId() <= 0 || request.spuId() == null) throw ApiV1Exception.rejected("VALIDATION_FAILED");
        return ServerResponseEntity.success(coupons.availableForProduct(request.spuId(), request.pageNum(), request.pageSize(), request.userId()));
    }
    private final MarketingCouponService coupons;
    public CouponFeignController(MarketingCouponService coupons){this.coupons=coupons;}
    @Override public ServerResponseEntity<Map<String,Object>> claim(CouponClaimRequest request){
        if(request==null||request.userId()==null||request.couponId()==null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","领券参数不完整");
        return ServerResponseEntity.success(coupons.claim(request.couponId(),request.userId(),request.idempotencyKey()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> mine(CouponMineRequest request){
        if(request==null||request.userId()==null||request.pageNum()==null||request.pageSize()==null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","本人券查询参数不完整");
        return ServerResponseEntity.success(coupons.mine(request.userId(),request.pageNum(),request.pageSize(),request.instanceStatus()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> adminPage(CouponAdminRequest r){check(r);return ServerResponseEntity.success(coupons.page("PLATFORM",null,value(r.pageNum(),1),value(r.pageSize(),20),r.keyword(),r.status()));}
    @Override public ServerResponseEntity<Map<String,Object>> adminDetail(CouponAdminRequest r){check(r);return ServerResponseEntity.success(coupons.detail("PLATFORM",null,id(r.couponId())));}
    @Override public ServerResponseEntity<Map<String,Object>> adminCreate(CouponAdminRequest r){check(r);return ServerResponseEntity.success(coupons.create("PLATFORM",null,r.actorId(),r.body()));}
    @Override public ServerResponseEntity<Map<String,Object>> adminUpdate(CouponAdminRequest r){check(r);return ServerResponseEntity.success(coupons.update("PLATFORM",null,r.actorId(),r.body()));}
    @Override public ServerResponseEntity<Map<String,Object>> adminDelete(CouponAdminRequest r){check(r);coupons.delete("PLATFORM",null,id(r.couponId()),value(r.version(),0));return ServerResponseEntity.success(Map.of("deleted",true));}
    @Override public ServerResponseEntity<Map<String,Object>> adminPublish(CouponAdminRequest r){check(r);return ServerResponseEntity.success(coupons.publish("PLATFORM",null,r.actorId(),id(r.couponId()),value(r.version(),0),r.idempotencyKey()));}
    @Override public ServerResponseEntity<Map<String,Object>> adminDisable(CouponAdminRequest r){check(r);return ServerResponseEntity.success(coupons.disable("PLATFORM",null,r.actorId(),id(r.couponId()),value(r.version(),0),r.reason(),r.idempotencyKey()));}
    @Override public ServerResponseEntity<Map<String,Object>> preview(MarketingCouponQuoteRequest r){if(r==null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","预览参数缺失");return ServerResponseEntity.success(coupons.preview(r));}
    @Override public ServerResponseEntity<Map<String,Object>> reserve(MarketingCouponReservationRequest r){if(r==null||r.userId()==null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","预占参数缺失");return ServerResponseEntity.success(coupons.reserve(r));}
    @Override public ServerResponseEntity<Map<String,Object>> confirmPaid(MarketingCouponSettlementRequest r){if(r==null||r.userId()==null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","支付确认参数缺失");return ServerResponseEntity.success(coupons.confirmPaid(r.userId(),r.paymentGroupId(),r.eventKey()));}
    @Override public ServerResponseEntity<Map<String,Object>> releaseUnpaid(MarketingCouponSettlementRequest r){if(r==null||r.userId()==null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","关单释放参数缺失");return ServerResponseEntity.success(coupons.releaseUnpaid(r.userId(),r.paymentGroupId(),r.eventKey()));}
    @Override public ServerResponseEntity<Map<String,Object>> queryResult(MarketingCouponQueryRequest r){if(r==null||r.userId()==null||r.paymentGroupId()==null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","优惠券恢复查询参数不完整");return ServerResponseEntity.success(coupons.queryResult(r.userId(),r.paymentGroupId()));}
    @Override public ServerResponseEntity<Map<String,Object>> applyRefund(MarketingCouponRefundRequest request) {
        return ServerResponseEntity.success(coupons.applyRefund(request));
    }
    @Override public ServerResponseEntity<Map<String,Object>> queryRefundResult(MarketingCouponRefundQueryRequest request) {
        if (request == null || request.userId() == null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "返券查询参数不完整");
        return ServerResponseEntity.success(coupons.queryRefundResult(request.userId(), request.businessKey()));
    }
    private void check(CouponAdminRequest r){if(r==null||r.actorId()==null||r.actorId()<=0)throw ApiV1Exception.rejected("FORBIDDEN");}
    private long id(String raw){try{if(raw==null||!raw.matches("[1-9][0-9]{0,18}"))throw new NumberFormatException();return Long.parseLong(raw);}catch(RuntimeException e){throw ApiV1Exception.fieldError("VALIDATION_FAILED","couponId","必须为Long范围内正十进制字符串");}}
    private int value(Integer v,int fallback){return v==null?fallback:v;}
}
