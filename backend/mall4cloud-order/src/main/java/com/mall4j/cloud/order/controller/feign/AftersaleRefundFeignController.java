package com.mall4j.cloud.order.controller.feign;

import com.mall4j.cloud.api.order.dto.AftersaleRefundAuthorizationQueryDTO;
import com.mall4j.cloud.api.order.dto.RefundResultEventDTO;
import com.mall4j.cloud.api.order.vo.AftersaleRefundAuthorizationVO;
import com.mall4j.cloud.api.order.vo.AftersaleRestockAuthorizationVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.service.MerchantAftersaleService;
import com.mall4j.cloud.order.service.MarketingRefundOutboxService;
import com.mall4j.cloud.api.order.vo.MarketingRefundResultVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Protected payment-to-order aftersale refund bridge. */
@RestController
@RequestMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/aftersales")
public class AftersaleRefundFeignController {
    private final MerchantAftersaleService service;
    @Autowired private MarketingRefundOutboxService marketingRefunds;
    public AftersaleRefundFeignController(MerchantAftersaleService service){this.service=service;}
    @PostMapping("/refund-authorization")
    public ServerResponseEntity<AftersaleRefundAuthorizationVO> authorization(@RequestBody AftersaleRefundAuthorizationQueryDTO query){
        return ServerResponseEntity.success(service.authorization(query));
    }
    @PostMapping("/refund-result")
    public ServerResponseEntity<Boolean> result(@RequestBody RefundResultEventDTO event){
        return ServerResponseEntity.success(service.receiveRefundResult(event));
    }
    @GetMapping("/restock-authorization")
    public ServerResponseEntity<AftersaleRestockAuthorizationVO> restock(@RequestParam("businessId") String businessId){
        return ServerResponseEntity.success(service.restockAuthorization(businessId));
    }
    @GetMapping("/marketing-refund-result")
    public ServerResponseEntity<MarketingRefundResultVO> marketingResult(@RequestParam("refundId") String refundId,@RequestParam("userId") Long userId){
        return ServerResponseEntity.success(marketingRefunds.result(refundId,userId));
    }
}
