package com.mall4j.cloud.user.feign;

import com.mall4j.cloud.api.user.dto.PointsGrantRequest;
import com.mall4j.cloud.api.user.dto.PointsReservationRequest;
import com.mall4j.cloud.api.user.dto.PointsPreviewRequest;
import com.mall4j.cloud.api.user.dto.PointsSettlementRequest;
import com.mall4j.cloud.api.user.dto.PointsReviewRewardRequest;
import com.mall4j.cloud.api.user.dto.PointsReservationQueryRequest;
import com.mall4j.cloud.api.user.dto.PointsRefundRequest;
import com.mall4j.cloud.api.user.dto.PointsRefundQueryRequest;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.user.service.PointsLedgerService;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Internal Feign endpoints are reachable only through the signed insider path, never through the public contract. */
@RestController
public class PointsFeignController implements PointsFeignClient {
    private final PointsLedgerService points;
    public PointsFeignController(PointsLedgerService points) { this.points=points; }
    @Override public ServerResponseEntity<Map<String,Object>> reserveExchange(PointsReservationRequest request){
        if(request==null || request.userId()==null || request.userId()<=0 || request.points()==null || request.points()<=0 || request.points()>Integer.MAX_VALUE || !Long.valueOf(0).equals(request.postCouponGoodsFee()) || request.paymentGroupId()==null || !request.paymentGroupId().startsWith("exchange-"))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        return ServerResponseEntity.success(points.reserveExchange(request.userId(),request.businessKey(),request.paymentGroupId(),request.points(),request.requestDigest(),request.lines()));
    }

    @Override public ServerResponseEntity<Map<String,Object>> replacementPreview(com.mall4j.cloud.api.user.dto.PointsReplacementPreviewRequest request){if(request==null||request.userId()==null||request.points()==null||request.postCouponGoodsFee()==null)throw ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(points.replacementPreview(request.userId(),request.sourceGroupId(),request.points(),request.postCouponGoodsFee()));}
    @Override public ServerResponseEntity<Map<String,Object>> replacementReserve(com.mall4j.cloud.api.user.dto.PointsReplacementReserveRequest request){if(request==null||request.reservation()==null)throw ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(points.replacementReserve(request.sourceGroupId(),request.reservation()));}
    @Override public ServerResponseEntity<Map<String,Object>> transferReservation(com.mall4j.cloud.api.user.dto.PointsReservationTransferRequest request) {
        if(request==null || request.userId()==null)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        return ServerResponseEntity.success(points.transferReservation(request.userId(),request.sourceGroupId(),request.targetGroupId(),request.requestDigest()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> preview(PointsPreviewRequest request) {
        if(request==null||request.userId()==null||request.requestedPoints()==null||request.postCouponGoodsFee()==null)
            throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","积分预览参数不完整");
        return ServerResponseEntity.success(points.preview(request.userId(),request.requestedPoints(),request.postCouponGoodsFee()));
    }

    @Override public ServerResponseEntity<Map<String,Object>> reserve(PointsReservationRequest request) {
        if(request==null||request.userId()==null||request.points()==null||request.postCouponGoodsFee()==null)
            throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","积分预占参数不完整");
        return ServerResponseEntity.success(points.reserve(request.userId(),request.businessKey(),request.paymentGroupId(),request.points(),request.postCouponGoodsFee(),request.requestDigest(),request.lines()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> confirmPaid(PointsSettlementRequest request) {
        if(request==null||request.userId()==null) throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","付款确认参数不完整");
        return ServerResponseEntity.success(points.confirmPaid(request.userId(),request.paymentGroupId(),request.eventKey()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> releaseUnpaid(PointsSettlementRequest request) {
        if(request==null||request.userId()==null) throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","关单释放参数不完整");
        return ServerResponseEntity.success(points.releaseUnpaid(request.userId(),request.paymentGroupId(),request.eventKey()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> grant(PointsGrantRequest request) {
        if(request==null||request.userId()==null||request.points()==null) throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","奖励参数不完整");
        if (!"PURCHASE_REWARD".equals(request.grantType()))
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "grantType", "通用赠分接口仅接受消费奖励；评价奖励必须通过主评价唯一接口");
        return ServerResponseEntity.success(points.grant(request.userId(),request.grantType(),request.businessKey(),request.points(),request.remark(),request.expiresAt()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> grantReviewReward(PointsReviewRewardRequest request) {
        if(request==null||request.userId()==null||request.orderItemId()==null||request.reviewId()==null||request.businessKey()==null)
            throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","评价奖励事实不完整");
        return ServerResponseEntity.success(points.grantReviewReward(request.userId(),request.orderItemId(),request.reviewId(),request.businessKey()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> queryResult(PointsReservationQueryRequest request) {
        if(request==null||request.userId()==null||request.businessKey()==null)throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","积分恢复查询参数不完整");
        return ServerResponseEntity.success(points.queryResult(request.userId(),request.businessKey()));
    }
    @Override public ServerResponseEntity<Map<String,Object>> applyRefund(PointsRefundRequest request) {
        return ServerResponseEntity.success(points.applyRefund(request));
    }
    @Override public ServerResponseEntity<Map<String,Object>> queryRefundResult(PointsRefundQueryRequest request) {
        if(request==null||request.userId()==null||request.businessKey()==null)
            throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","积分退款恢复查询参数不完整");
        return ServerResponseEntity.success(points.queryRefundResult(request.userId(),request.businessKey()));
    }
}
