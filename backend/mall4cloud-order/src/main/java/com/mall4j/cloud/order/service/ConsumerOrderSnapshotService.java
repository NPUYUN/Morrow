package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.vo.OrderShopVO;
import org.springframework.stereotype.Service;
import java.util.*;

/** Reads immutable checkout evidence; never substitutes catalogue prices or a live address. */
@Service
public class ConsumerOrderSnapshotService {
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.jdbc.core.JdbcTemplate marketingJdbc;
    private final CheckoutMapper checkout;
    private final ObjectMapper json;
    public ConsumerOrderSnapshotService(CheckoutMapper checkout,ObjectMapper json) { this.checkout=checkout;this.json=json; }
    public void enrich(OrderShopVO target,Order order,long userId) {
        target.setFees(null);target.setInvoice(null);target.setRemarks(null);target.setAllocations(List.of());
        Map<String,String> reasons=new LinkedHashMap<>();
        var snapshot=checkout.getOrderSettlementSnapshot(order.getOrderId(),userId);
        if(snapshot!=null && Objects.equals(snapshot.getOrderId(),order.getOrderId()) && Objects.equals(snapshot.getUserId(),userId)
                && Objects.equals(snapshot.getShopId(),order.getShopId()) && OrderSettlementSources.trusted(snapshot.getSource())
                && validFees(snapshot.getGoodsFee(),snapshot.getDiscountFee(),snapshot.getPointsFee(),snapshot.getFreightFee(),snapshot.getPayableFee())) {
            Map<String,Object> fees=new LinkedHashMap<>();
            fees.put("goodsFee",snapshot.getGoodsFee()); fees.put("discountFee",snapshot.getDiscountFee());
            fees.put("pointsFee",snapshot.getPointsFee()); fees.put("freightFee",snapshot.getFreightFee()); fees.put("payableFee",snapshot.getPayableFee());
            target.setFees(fees);
            var lines=checkout.getOrderItemSettlementSnapshots(order.getOrderId(),userId);
            var marketingRows=marketingJdbc.queryForList("SELECT * FROM effective_order_item_marketing_allocation WHERE order_id=? AND user_id=? AND quote_id=?",order.getOrderId(),userId,snapshot.getQuoteId());
            var orderItems=target.getOrderItems();
            if(lines!=null && orderItems!=null && !orderItems.isEmpty() && lines.size()==orderItems.size()) {
                List<com.mall4j.cloud.order.vo.app.OrderAllocationSnapshotVO> allocations=new ArrayList<>();
                Set<Long> seen=new HashSet<>();long gross=0,net=0;
                for(var line:lines) {
                    var item=orderItems.stream().filter(value -> Objects.equals(value.getOrderItemId(),line.getOrderItemId())).findFirst().orElse(null);
                    if(item==null || item.getSkuId()==null || item.getCount()==null || item.getCount()<=0
                            || !Objects.equals(line.getGrossGoodsFee(),item.getSpuTotalAmount())
                            || !seen.add(line.getOrderItemId()) || !Objects.equals(line.getOrderId(),order.getOrderId())
                            || !Objects.equals(line.getUserId(),userId) || !Objects.equals(line.getShopId(),order.getShopId())
                            || !Objects.equals(line.getQuoteId(),snapshot.getQuoteId()) || !OrderSettlementSources.trusted(line.getSource())
                            || !Objects.equals(line.getQuantity(),item.getCount()) || line.getGrossGoodsFee()==null || line.getPaidGoodsFee()==null
                            || line.getGrossGoodsFee()<0 || line.getGrossGoodsFee()>1_000_000_000_000L || line.getPaidGoodsFee()<0 || line.getPaidGoodsFee()>line.getGrossGoodsFee()) break;
                    gross+=line.getGrossGoodsFee();net+=line.getPaidGoodsFee();
                    var matching=marketingRows.stream().filter(row->Objects.equals(row.get("order_item_id").toString(),line.getOrderItemId().toString())).toList();
                    Long shopFee=snapshot.getDiscountFee()==0?0L:null,platformFee=snapshot.getDiscountFee()==0?0L:null,pointsFee=snapshot.getPointsFee()==0?0L:null;
                    if(matching.size()==1){var row=matching.get(0);long goods=((Number)row.get("goods_fee")).longValue(),shop=((Number)row.get("shop_coupon_fee")).longValue(),platform=((Number)row.get("platform_coupon_fee")).longValue(),points=((Number)row.get("points_fee")).longValue(),paid=((Number)row.get("paid_goods_fee")).longValue();
                        if(goods!=line.getGrossGoodsFee() || paid!=line.getPaidGoodsFee() || shop<0 || platform<0 || points<0 || goods-shop-platform-points!=paid)throw new IllegalStateException("Stored marketing allocation disagrees with settlement");shopFee=shop;platformFee=platform;pointsFee=points;
                    }
                    allocations.add(new com.mall4j.cloud.order.vo.app.OrderAllocationSnapshotVO(line.getOrderItemId().toString(),item.getSkuId().toString(),line.getGrossGoodsFee(),shopFee,platformFee,pointsFee,line.getPaidGoodsFee(),null,"奖励按支付组流水记录，未保存逐行奖励数"));
                }
                if(allocations.size()==orderItems.size() && gross==snapshot.getGoodsFee() && net+snapshot.getFreightFee()==snapshot.getPayableFee())
                    target.setAllocations(allocations);
            }
            if("POINT_EXCHANGE_SNAPSHOT".equals(snapshot.getSource())){target.setInvoice(Map.of("type","NONE"));target.setRemarks("");}
            var quote=snapshot.getQuoteId()==null ? null : checkout.getQuote(snapshot.getQuoteId(),userId);
            if(quote!=null && Objects.equals(quote.getUserId(),userId) && quote.getRequestJson()!=null) {
                try {
                    var request=json.readTree(quote.getRequestJson());
                    if(!request.isObject()) throw new IllegalArgumentException("Invalid persisted request");
                    var invoice=request.get("invoice");
                    if(invoice==null || invoice.isNull()) target.setInvoice(Map.of("type","NONE"));
                    else if(invoice.isObject() && Set.of("NONE","ORDINARY","VAT").contains(invoice.path("type").asText())) {
                        Map<String,Object> value=new LinkedHashMap<>();
                        for(String field:List.of("type","title","taxNumber","bankName","bankAccount","companyAddress","companyPhone")) {
                            var node=invoice.get(field); if(node!=null && node.isTextual()) value.put(field,node.textValue());
                        }
                        String type=Objects.toString(value.get("type"),"");
                        List<String> required="NONE".equals(type) ? List.of("type") : "ORDINARY".equals(type) ? List.of("type","title","taxNumber")
                                : List.of("type","title","taxNumber","bankName","bankAccount","companyAddress","companyPhone");
                        if(required.stream().allMatch(field -> value.get(field) instanceof String text && !text.isBlank())) target.setInvoice(value);
                    }
                    var remarks=request.path("remarksByShop").get(order.getShopId().toString());
                    target.setRemarks(remarks!=null && remarks.isTextual() ? remarks.textValue() : "");
                } catch(com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException ignored) {
                    reasons.put("invoice","历史发票申请快照不可读取"); reasons.put("remarks","历史备注快照不可读取");
                }
            }
        } else reasons.put("fees","历史订单缺少可核验的结算费用快照");
        if(target.getInvoice()==null) reasons.putIfAbsent("invoice","历史订单未保存发票申请快照");
        if(target.getRemarks()==null) reasons.putIfAbsent("remarks","历史订单未保存备注快照");
        if(target.getAllocations().isEmpty()) reasons.put("allocations","未找到可核验且完整匹配订单行的结算分摊快照");
        if(target.getOrderAddr()==null) reasons.put("orderAddr","历史订单没有可读取的地址快照");
        else if(target.getOrderAddr().getUnavailableReason()!=null) reasons.put("orderAddr",target.getOrderAddr().getUnavailableReason());
        target.setUnavailableReasons(reasons);
    }
    private boolean validFees(Long goods,Long discount,Long points,Long freight,Long payable) {
        return goods!=null && discount!=null && points!=null && freight!=null && payable!=null
                && goods>=0 && discount>=0 && points>=0 && freight>=0 && payable>=0
                && goods<=1_000_000_000_000L && discount<=goods && points<=goods-discount
                && freight<=1_000_000_000_000L && payable<=1_000_000_000_000L && goods-discount-points+freight==payable;
    }
}
