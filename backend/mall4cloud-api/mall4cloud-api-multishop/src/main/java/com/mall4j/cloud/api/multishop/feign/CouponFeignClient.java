package com.mall4j.cloud.api.multishop.feign;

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
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Map;

@FeignClient(value="mall4cloud-multishop",contextId="marketingCoupon")
public interface CouponFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/replacement-preview")
    ServerResponseEntity<Map<String,Object>> replacementPreview(@RequestBody com.mall4j.cloud.api.multishop.dto.CouponReplacementPreviewRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/replacement-reserve")
    ServerResponseEntity<Map<String,Object>> replacementReserve(@RequestBody com.mall4j.cloud.api.multishop.dto.CouponReplacementReserveRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/transfer-reservation")
    ServerResponseEntity<Map<String,Object>> transferReservation(@RequestBody com.mall4j.cloud.api.multishop.dto.CouponReservationTransferRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/eligibility")
    ServerResponseEntity<Map<String,Object>> eligibility(@RequestBody CouponEligibilityRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/claim")
    ServerResponseEntity<Map<String,Object>> claim(@RequestBody CouponClaimRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/mine")
    ServerResponseEntity<Map<String,Object>> mine(@RequestBody CouponMineRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/admin/page")
    ServerResponseEntity<Map<String,Object>> adminPage(@RequestBody CouponAdminRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/admin/detail")
    ServerResponseEntity<Map<String,Object>> adminDetail(@RequestBody CouponAdminRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/admin/create")
    ServerResponseEntity<Map<String,Object>> adminCreate(@RequestBody CouponAdminRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/admin/update")
    ServerResponseEntity<Map<String,Object>> adminUpdate(@RequestBody CouponAdminRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/admin/delete")
    ServerResponseEntity<Map<String,Object>> adminDelete(@RequestBody CouponAdminRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/admin/publish")
    ServerResponseEntity<Map<String,Object>> adminPublish(@RequestBody CouponAdminRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/admin/disable")
    ServerResponseEntity<Map<String,Object>> adminDisable(@RequestBody CouponAdminRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/preview")
    ServerResponseEntity<Map<String,Object>> preview(@RequestBody MarketingCouponQuoteRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/reserve")
    ServerResponseEntity<Map<String,Object>> reserve(@RequestBody MarketingCouponReservationRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/confirm-paid")
    ServerResponseEntity<Map<String,Object>> confirmPaid(@RequestBody MarketingCouponSettlementRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/release-unpaid")
    ServerResponseEntity<Map<String,Object>> releaseUnpaid(@RequestBody MarketingCouponSettlementRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/query-result")
    ServerResponseEntity<Map<String,Object>> queryResult(@RequestBody MarketingCouponQueryRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/refunds/apply")
    ServerResponseEntity<Map<String,Object>> applyRefund(@RequestBody MarketingCouponRefundRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/marketing/coupons/refunds/query-result")
    ServerResponseEntity<Map<String,Object>> queryRefundResult(@RequestBody MarketingCouponRefundQueryRequest request);
}
