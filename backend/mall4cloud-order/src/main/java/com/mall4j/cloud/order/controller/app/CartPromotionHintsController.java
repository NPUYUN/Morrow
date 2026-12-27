package com.mall4j.cloud.order.controller.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.product.feign.ProductFeignClient;
import com.mall4j.cloud.api.product.feign.ShopCartFeignClient;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.service.checkout.CheckoutPricingService;
import com.mall4j.cloud.order.service.checkout.FreightPricingService;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/a/cart")
public class CartPromotionHintsController {
    private final ShopCartFeignClient carts;
    private final ProductFeignClient products;
    private final UserAddrFeignClient addresses;
    private final FreightPricingService freight;
    public CartPromotionHintsController(ShopCartFeignClient carts,ProductFeignClient products,UserAddrFeignClient addresses,FreightPricingService freight){this.carts=carts;this.products=products;this.addresses=addresses;this.freight=freight;}
    @ExceptionHandler(CheckoutException.class)
    public ServerResponseEntity<?> checkoutError(CheckoutException ex) {
        var response=new ServerResponseEntity<Object>();
        String code=com.mall4j.cloud.order.service.checkout.CheckoutPublicErrorCode.normalize(ex.getReason());
        response.setCode(code);response.setMsg(ex.getMessage());
        var source=ex.getData();
        response.setData(new com.mall4j.cloud.order.vo.app.CheckoutErrorData(code,source.skuId(),source.requestedCount(),source.availableStock(),source.latestQuote(),source.details()));
        return response;
    }
    @PostMapping("/promotion-hints")
    public ServerResponseEntity<Map<String,Object>> hints(@RequestBody JsonNode body){
        var user=AuthUserContext.get(); if(user==null || user.getUserId()==null || !Integer.valueOf(0).equals(user.getSysType()))throw new CheckoutException("FORBIDDEN","请先登录消费者账号");
        if(body==null || !body.isObject() || !body.path("cartItemIds").isArray())throw new CheckoutException("VALIDATION_ERROR","请选择购物车商品");
        body.fieldNames().forEachRemaining(field->{if(!Set.of("cartItemIds","addressId").contains(field))throw new CheckoutException("VALIDATION_ERROR","不支持的字段");});
        List<String> raw=new ArrayList<>(); for(JsonNode id:body.path("cartItemIds")){if(!id.isTextual())throw new CheckoutException("VALIDATION_ERROR","商品编号无效");raw.add(id.textValue());}
        List<Long> ids=CheckoutPricingService.parseCartIds(raw); Long province=null;
        if(body.hasNonNull("addressId")){if(!body.get("addressId").isTextual())throw new CheckoutException("VALIDATION_ERROR","地址编号无效");var result=addresses.getUserAddrByAddrId(CheckoutPricingService.parseAddressId(body.get("addressId").textValue()));if(result==null||!result.isSuccess()||result.getData()==null)throw new CheckoutException("ADDRESS_REQUIRED","地址不存在或无权使用");province=result.getData().getProvinceId();}
        var fetched=carts.getShopCartItemsByCartItemIds(user.getUserId(),ids);
        if(fetched==null || !fetched.isSuccess() || fetched.getData()==null)throw new CheckoutException("SERVICE_UNAVAILABLE","购物车暂不可用");
        Map<Long,ShopCartItemVO> items=fetched.getData().stream().filter(item->item.getCartItemId()!=null).collect(Collectors.toMap(ShopCartItemVO::getCartItemId,item->item,(a,b)->a));
        Map<Long,Long> totals=new LinkedHashMap<>();
        Map<Long, FreightPricingService.Dimensions> dimensionsByShop = new HashMap<>();
        for(Long id:ids){var item=items.get(id);if(item==null || !Objects.equals(item.getIsChecked(),1) || item.getShopId()==null || item.getCount()==null || item.getCount()<=0)throw new CheckoutException("CART_ITEM_INVALID","购物车选择已变化");
            var response=products.getAvailability(item.getSpuId(),item.getSkuId(),item.getCount());var product=response!=null&&response.isSuccess()?response.getData():null;
            if(product==null || !Boolean.TRUE.equals(product.getAvailable()) || !Objects.equals(product.getShopId(),item.getShopId()) || product.getSkuPriceFee()==null || product.getSkuPriceFee()<0)throw new CheckoutException("PRODUCT_UNAVAILABLE","商品价格或可售状态无法确认");
            totals.merge(item.getShopId(),Math.multiplyExact(product.getSkuPriceFee(),item.getCount().longValue()),Math::addExact);
            dimensionsByShop.merge(item.getShopId(),
                    FreightPricingService.Dimensions.forSku(product.getWeightKg(), product.getVolumeM3(), item.getCount()),
                    FreightPricingService.Dimensions::plus);
        }
        List<Map<String,Object>> result=new ArrayList<>();
        for(var entry:totals.entrySet()){var value=freight.evaluate(entry.getKey(),province,entry.getValue(),()->dimensionsByShop.get(entry.getKey()));Map<String,Object> row=new LinkedHashMap<>();row.put("shopId",entry.getKey().toString());row.put("status",value.status());row.put("basisFee",value.basisFee());row.put("thresholdFee",value.thresholdFee());row.put("differenceFee",value.differenceFee());row.put("freightFee",value.fee());row.put("ruleVersion",value.ruleVersion());result.add(row);}
        return ServerResponseEntity.success(Map.of("shops",result));
    }
}
