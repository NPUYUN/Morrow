package com.mall4j.cloud.multishop.controller.app;

import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.ShopDetailService;
import com.mall4j.cloud.multishop.vo.ShopHeadInfoVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Objects;
import java.util.ArrayList;
import java.util.Map;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.api.product.feign.SpuFeignClient;
import com.mall4j.cloud.multishop.service.ShopServicePolicyService;

/**
 * @Author lth
 * @Date 2021/6/29 18:39
 */
@RequestMapping(value = "/ua/shop_detail")
@RestController("appShopDetailController")
@Tag(name = "app-店铺详情信息")
public class ShopDetailController {

    @Autowired
    private ShopDetailService shopDetailService;

    @Autowired private ShopServicePolicyService policyService;
    @Autowired private SpuFeignClient products;
    @Autowired private com.mall4j.cloud.multishop.service.ShopFreightRuleService freightRules;

    @GetMapping("/check_shop_name")
    @Operation(summary = "验证店铺名称是否重名" , description = "验证店铺名称是否重名")
    public ServerResponseEntity<Boolean> checkShopName(@RequestParam("shopName") String shopName) {
        Boolean res = shopDetailService.checkShopName(shopName);
        return ServerResponseEntity.success(res);
    }

    @GetMapping("/head_info")
    @Operation(summary = "店铺头部信息" , description = "店铺头部信息")
    public ServerResponseEntity<ShopHeadInfoVO> getShopHeadInfo(Long shopId, @RequestParam(required=false) Long spuId) {
        ShopHeadInfoVO shopHeadInfoVO = new ShopHeadInfoVO();
        ShopDetailVO shopDetailVO = shopDetailService.getByShopId(shopId);
        if (Objects.isNull(shopDetailVO)) {
            throw new Mall4cloudException("店铺不存在");
        }
        shopHeadInfoVO.setShopStatus(shopDetailVO.getShopStatus());
        if (!Objects.equals(shopDetailVO.getShopStatus(), 1)) {
            return ServerResponseEntity.success(shopHeadInfoVO);
        }
        shopHeadInfoVO.setShopId(shopId);
        shopHeadInfoVO.setType(shopDetailVO.getType());
        shopHeadInfoVO.setIntro(shopDetailVO.getIntro());
        shopHeadInfoVO.setShopLogo(shopDetailVO.getShopLogo());
        shopHeadInfoVO.setShopName(shopDetailVO.getShopName());
        shopHeadInfoVO.setMobileBackgroundPic(shopDetailVO.getMobileBackgroundPic());
        var policy = policyService.projection(shopId);
        var promises = new ArrayList<Map<String,String>>();
        if (spuId != null) {
            if (spuId <= 0) throw ApiV1Exception.rejected("VALIDATION_FAILED");
            var product = products.consumerPolicy(spuId);
            if (product == null || !product.isSuccess() || product.getData() == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if (!Objects.equals(product.getData().getShopId(), shopId)) throw ApiV1Exception.rejected("NOT_FOUND");
            if (Boolean.TRUE.equals(policy.get("sevenDayEnabled")) && Boolean.TRUE.equals(product.getData().getSupportsSevenDay())) promises.add(Map.of("code","RETURN_7D","label","支持七天无理由","icon","return"));
        }
        if (Boolean.TRUE.equals(policy.get("invoiceRequestEnabled"))) promises.add(Map.of("code","INVOICE_REQUEST","label","支持发票申请","icon","check"));
        String hours = Objects.toString(policy.get("customerServiceHours"), "");
        if (!hours.isBlank()) promises.add(Map.of("code","CUSTOMER_SERVICE","label","客服时间 " + hours,"icon","service"));
        var freight = freightRules.projection(shopId);
        if (Boolean.TRUE.equals(freight.get("configured")) && freight.get("freeThresholdFee") instanceof Number threshold) {
            java.math.BigDecimal yuan = java.math.BigDecimal.valueOf(threshold.longValue(), 2).stripTrailingZeros();
            promises.add(Map.of("code","FREE_SHIPPING_THRESHOLD","label","满 " + yuan.toPlainString() + " 元包邮","icon","truck"));
        }
        shopHeadInfoVO.setServicePromises(promises);
        return ServerResponseEntity.success(shopHeadInfoVO);
    }
}
