package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.product.dto.CommercialPriceRequest;
import com.mall4j.cloud.api.product.vo.CommercialPrice;
import com.mall4j.cloud.api.multishop.dto.ActivityPreviewRequest;
import com.mall4j.cloud.api.multishop.feign.ActivityTransactionFeignClient;
import com.mall4j.cloud.api.multishop.vo.ActivityOffer;
import com.mall4j.cloud.api.user.feign.MemberFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class CommercialPricingService {
    @org.springframework.beans.factory.annotation.Autowired private ProductAvailabilityService availability;
    private final JdbcTemplate jdbc;private final MemberFeignClient members;private final ActivityTransactionFeignClient activities;
    public CommercialPricingService(JdbcTemplate jdbc,MemberFeignClient members,ActivityTransactionFeignClient activities){this.jdbc=jdbc;this.members=members;this.activities=activities;}
    public CommercialPrice price(CommercialPriceRequest request){
        if(request==null || request.skuId()==null || request.skuId()<=0 || request.quantity()<1 || request.quantity()>999 || request.userId()!=null && request.userId()<=0)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        var rows=jdbc.queryForList("SELECT s.sku_id,s.spu_id,s.price_fee,s.status,p.shop_id,p.status AS spu_status FROM sku s JOIN spu p ON p.spu_id=s.spu_id WHERE s.sku_id=?",request.skuId());
        if(rows.isEmpty() || ((Number)rows.get(0).get("status")).intValue()!=1)throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");
        var sale=availability.getSpuSaleability(((Number)rows.get(0).get("spu_id")).longValue());
        if(sale==null || !Boolean.TRUE.equals(sale.getAvailable()) && !(sale.isOutOfStock() && request.existingOrderItemIds()!=null && !request.existingOrderItemIds().isEmpty()))throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");
        var sku=rows.get(0);long base=((Number)sku.get("price_fee")).longValue(),price=base;Long memberFee=null;String level=null,activity=null,source="BASE";Integer memberVersion=null,activityVersion=null;Long activityFee=null;
        if(base<0 || base>1_000_000_000_000L)throw ApiV1Exception.rejected("PRODUCT_UNAVAILABLE");
        if(request.userId()!=null){
            var member=members.identity(request.userId());if(member==null || !member.isSuccess() || member.getData()==null || !member.getData().active())throw ApiV1Exception.rejected("FORBIDDEN");level=member.getData().memberLevelId();
            var prices=jdbc.queryForList("SELECT m.price_fee,r.version FROM sku_member_price m JOIN sku_member_price_revision r ON r.sku_id=m.sku_id WHERE m.sku_id=? AND m.member_level_id=?",request.skuId(),Long.valueOf(level));
            if(!prices.isEmpty()){memberFee=((Number)prices.get(0).get("price_fee")).longValue();memberVersion=((Number)prices.get(0).get("version")).intValue();if(memberFee<price){price=memberFee;source="MEMBER";}}
        }
        var result=activities.preview(new ActivityPreviewRequest(request.userId(),request.skuId(),request.quantity(),request.existingOrderItemIds()));
        if(result==null || !result.isSuccess() || result.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        for(ActivityOffer offer:result.getData())if(offer.availableQuantity()>=request.quantity() && offer.remainingLimit()>=request.quantity() && offer.priceFee()<price){price=offer.priceFee();source="ACTIVITY";activity=offer.activityId();activityVersion=offer.version();activityFee=offer.priceFee();}
        return new CommercialPrice(request.skuId().toString(),sku.get("shop_id").toString(),base,memberFee,level,memberVersion,activity,activityVersion,activityFee,price,source);
    }
}
