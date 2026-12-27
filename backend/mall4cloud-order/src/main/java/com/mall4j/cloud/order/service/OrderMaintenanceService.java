package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.*;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.*;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.service.checkout.FreightPricingService;
import com.mall4j.cloud.order.vo.OrderShopVO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@Service
public class OrderMaintenanceService {
    private final JdbcTemplate jdbc;private final ConsumerOrderQueryMapper orders;private final CheckoutMapper checkout;
    private final AftersaleMapper aftersales;private final OrderShippingMapper shipping;private final PaymentRefundGuard refunds;
    private final UserAddrFeignClient users;private final OrderAddrService addresses;private final FreightPricingService freight;
    private final ConsumerOrderDetailService details;private final ObjectMapper json;
    public OrderMaintenanceService(JdbcTemplate jdbc,ConsumerOrderQueryMapper orders,CheckoutMapper checkout,AftersaleMapper aftersales,OrderShippingMapper shipping,PaymentRefundGuard refunds,UserAddrFeignClient users,OrderAddrService addresses,FreightPricingService freight,ConsumerOrderDetailService details,ObjectMapper json){this.jdbc=jdbc;this.orders=orders;this.checkout=checkout;this.aftersales=aftersales;this.shipping=shipping;this.refunds=refunds;this.users=users;this.addresses=addresses;this.freight=freight;this.details=details;this.json=json;}
    @Transactional(rollbackFor=Exception.class)
    public OrderShopVO address(long orderId,JsonNode input){
        var actor=BusinessAccess.identity(0);long user=actor.getUserId();
        fields(input,Set.of("addressId","version","reason"),"addressId","version","reason");
        long addressId=id(text(input,"addressId",1,19));int expected=version(input);String reason=text(input,"reason",1,200);
        String digest=hash(addressId+"|"+expected+"|"+reason);
        aftersales.insertFulfillmentGuard(orderId);if(!Objects.equals(aftersales.lockFulfillmentGuard(orderId),orderId))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        var order=orders.selectOwnedOrderForUpdate(orderId,user);if(order==null)throw ApiV1Exception.rejected("NOT_FOUND");
        var previous=jdbc.queryForList("SELECT request_digest FROM order_address_change WHERE order_id=? AND source_version=? AND user_id=?",orderId,expected,user);
        if(!previous.isEmpty()){if(!digest.equals(previous.get(0).get("request_digest")))throw ApiV1Exception.rejected("VERSION_CONFLICT");return details.detail(actor,Long.toString(orderId));}
        if(!Objects.equals(order.getVersion(),(long)expected))throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(Integer.valueOf(1).equals(order.getStatus()))throw ApiV1Exception.rejected("ADDRESS_CHANGE_REQUIRES_REQUOTE");
        if(!Integer.valueOf(2).equals(order.getStatus()) || !Integer.valueOf(1).equals(order.getIsPayed()) || aftersales.hasBlockingAftersale(orderId) || shipping.getShipment(orderId,order.getShopId())!=null)throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        var group=checkout.getPaymentGroupByOrder(orderId,user);if(group==null || !"PAID".equals(group.getStatus()) || refunds.hasUnresolved(group.getPaymentGroupId(),user))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        var settlement=checkout.getOrderSettlementSnapshot(orderId,user);var original=addresses.getByOrderAddrId(order.getOrderAddrId());
        if(settlement==null || settlement.getGoodsFee()==null || settlement.getFreightFee()==null || original==null || !Objects.equals(original.getUserId(),user))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        Map<String,Object> source;
        try{var response=users.ownedSnapshot(user,addressId);if(response==null || !response.isSuccess() || response.getData()==null)throw ApiV1Exception.rejected("NOT_FOUND");source=response.getData();}
        catch(ApiV1Exception ex){throw ex;}catch(Exception unavailable){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        if(!Long.toString(addressId).equals(Objects.toString(source.get("addrId"))) || source.get("unavailableReason")!=null)throw ApiV1Exception.rejected("NOT_FOUND");
        OrderAddr snapshot;
        try{var raw=new LinkedHashMap<String,Object>();for(String name:List.of("consignee","mobile","provinceId","province","cityId","city","areaId","area","addr","postCode"))raw.put(name,source.get(name));snapshot=json.convertValue(raw,OrderAddr.class);}
        catch(Exception invalid){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        if(snapshot.getProvinceId()==null || snapshot.getCityId()==null || snapshot.getAreaId()==null)throw ApiV1Exception.rejected("REGION_INVALID");
        Integer ruleVersion=null;
        if (!Objects.equals(original.getProvinceId(), snapshot.getProvinceId())) {
            FreightPricingService.Result price;
            try {
                price = freight.require(order.getShopId(), snapshot.getProvinceId(), settlement.getGoodsFee(),
                        () -> originalDimensions(settlement.getFreightBasisJson()));
            } catch (CheckoutException unavailable) {
                throw field("addressId", "无法确认新地址的运费，请联系商家协调");
            }
            if (!Objects.equals(price.fee(), settlement.getFreightFee())) {
                throw field("addressId", "新地址会改变已付运费，请联系商家协调或取消后重新购买");
            }
            ruleVersion = price.ruleVersion();
        }
        snapshot.setUserId(user);snapshot.setOrderAddrId(null);addresses.save(snapshot);
        if(snapshot.getOrderAddrId()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(jdbc.update("UPDATE `order` SET order_addr_id=?,version=version+1,update_time=UTC_TIMESTAMP() WHERE order_id=? AND user_id=? AND version=? AND status=2 AND is_payed=1",snapshot.getOrderAddrId(),orderId,user,expected)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        jdbc.update("INSERT INTO order_address_change(order_id,user_id,source_version,request_digest,old_snapshot_id,new_snapshot_id,reason,freight_fee,checked_rule_version) VALUES(?,?,?,?,?,?,?,?,?)",orderId,user,expected,digest,original.getOrderAddrId(),snapshot.getOrderAddrId(),reason,settlement.getFreightFee(),ruleVersion);
        return details.detail(actor,Long.toString(orderId));
    }

    private FreightPricingService.Dimensions originalDimensions(String basisJson) {
        if (basisJson == null) return null;
        try {
            var basis = json.readValue(basisJson, CheckoutQuoteSnapshot.FreightBasis.class);
            return new FreightPricingService.Dimensions(basis.weightKg() == null ? null : new BigDecimal(basis.weightKg()),
                    basis.volumeM3() == null ? null : new BigDecimal(basis.volumeM3()));
        } catch (Exception invalid) {
            throw new CheckoutException("SERVICE_UNAVAILABLE", "原订单配送规格无法读取");
        }
    }
    private String hash(String value){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);}}
}
