package com.mall4j.cloud.multishop.controller.app;

import com.mall4j.cloud.common.util.BusinessInput;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.ShopDetailService;
import com.mall4j.cloud.multishop.service.ShopSearchService;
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
    @Autowired private ShopSearchService shopSearch;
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
    public ServerResponseEntity<ShopHeadInfoVO> getShopHeadInfo(@RequestParam("shopId") String rawShopId,
                                                               @RequestParam(value="spuId", required=false) String rawSpuId) {
        long shopId = BusinessInput.id(rawShopId);
        Long spuId = rawSpuId == null ? null : BusinessInput.id(rawSpuId);
        var shop = shopSearch.header(shopId);
        if (!"OPEN".equals(shop.businessStatus())) {
            return ServerResponseEntity.success(new ShopHeadInfoVO(shop, java.util.List.of()));
        }
        var policy = policyService.projection(shopId);
        var promises = new ArrayList<Map<String,String>>();
        if (spuId != null) {
            var product = products.consumerPolicy(spuId);
            if (product == null || !product.isSuccess() || product.getData() == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if (!Objects.equals(product.getData().getShopId(), shopId)) throw ApiV1Exception.rejected("NOT_FOUND");
            if (Boolean.TRUE.equals(policy.get("sevenDayEnabled")) && Boolean.TRUE.equals(product.getData().getSupportsSevenDay())) promises.add(Map.of("code","RETURN_7D","label","支持七天无理由","icon","return"));
        }
        if (Boolean.TRUE.equals(policy.get("invoiceRequestEnabled"))) promises.add(Map.of("code","INVOICE_REQUEST","label","支持发票申请","icon","check"));
        String hours = Objects.toString(policy.get("customerServiceHours"), "");
        if (!hours.isBlank()) promises.add(Map.of("code","CUSTOMER_SERVICE","label", hours.length() > 95 ? hours : "客服时间 " + hours,"icon","service"));
        var freight = freightRules.projection(shopId);
        if (Boolean.TRUE.equals(freight.get("configured")) && freight.get("freeThresholdFee") instanceof Number threshold) {
            java.math.BigDecimal yuan = java.math.BigDecimal.valueOf(threshold.longValue(), 2).stripTrailingZeros();
            promises.add(Map.of("code","FREE_SHIPPING_THRESHOLD","label","满 " + yuan.toPlainString() + " 元包邮","icon","truck"));
        }
        return ServerResponseEntity.success(new ShopHeadInfoVO(shop, promises));
    }
}
