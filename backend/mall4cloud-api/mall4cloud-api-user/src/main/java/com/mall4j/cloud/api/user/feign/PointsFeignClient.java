package com.mall4j.cloud.api.user.feign;

import com.mall4j.cloud.api.user.dto.PointsGrantRequest;
import com.mall4j.cloud.api.user.dto.PointsReservationRequest;
import com.mall4j.cloud.api.user.dto.PointsPreviewRequest;
import com.mall4j.cloud.api.user.dto.PointsSettlementRequest;
import com.mall4j.cloud.api.user.dto.PointsReviewRewardRequest;
import com.mall4j.cloud.api.user.dto.PointsReservationQueryRequest;
import com.mall4j.cloud.api.user.dto.PointsRefundRequest;
import com.mall4j.cloud.api.user.dto.PointsRefundQueryRequest;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Map;

/** Server-to-server points lifecycle bridge. The insider prefix is authenticated by FeignInsideAuthConfig. */
@FeignClient(value = "mall4cloud-user", contextId = "points")
public interface PointsFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/points/exchange-reserve")
    ServerResponseEntity<Map<String,Object>> reserveExchange(@RequestBody PointsReservationRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/points/replacement-preview")
    ServerResponseEntity<Map<String,Object>> replacementPreview(@RequestBody com.mall4j.cloud.api.user.dto.PointsReplacementPreviewRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/points/replacement-reserve")
    ServerResponseEntity<Map<String,Object>> replacementReserve(@RequestBody com.mall4j.cloud.api.user.dto.PointsReplacementReserveRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/transfer-reservation")
    ServerResponseEntity<Map<String,Object>> transferReservation(@RequestBody com.mall4j.cloud.api.user.dto.PointsReservationTransferRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/preview")
    ServerResponseEntity<Map<String,Object>> preview(@RequestBody PointsPreviewRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/reserve")
    ServerResponseEntity<Map<String,Object>> reserve(@RequestBody PointsReservationRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/confirm-paid")
    ServerResponseEntity<Map<String,Object>> confirmPaid(@RequestBody PointsSettlementRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/release-unpaid")
    ServerResponseEntity<Map<String,Object>> releaseUnpaid(@RequestBody PointsSettlementRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/grant")
    ServerResponseEntity<Map<String,Object>> grant(@RequestBody PointsGrantRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/review-reward")
    ServerResponseEntity<Map<String,Object>> grantReviewReward(@RequestBody PointsReviewRewardRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/query-result")
    ServerResponseEntity<Map<String,Object>> queryResult(@RequestBody PointsReservationQueryRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/refunds/apply")
    ServerResponseEntity<Map<String,Object>> applyRefund(@RequestBody PointsRefundRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/points/refunds/query-result")
    ServerResponseEntity<Map<String,Object>> queryRefundResult(@RequestBody PointsRefundQueryRequest request);
}
