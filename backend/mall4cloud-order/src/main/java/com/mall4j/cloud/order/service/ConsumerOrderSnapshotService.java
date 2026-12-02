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
    private final CheckoutMapper checkout;
    private final ObjectMapper json;
    public ConsumerOrderSnapshotService(CheckoutMapper checkout,ObjectMapper json) { this.checkout=checkout;this.json=json; }
    public void enrich(OrderShopVO target,Order order,long userId) {
        target.setFees(null);target.setInvoice(null);target.setRemarks(null);target.setAllocations(List.of());
        Map<String,String> reasons=new LinkedHashMap<>();
        var snapshot=checkout.getOrderSettlementSnapshot(order.getOrderId(),userId);
        if(snapshot!=null && Objects.equals(snapshot.getOrderId(),order.getOrderId()) && Objects.equals(snapshot.getUserId(),userId)
                && Objects.equals(snapshot.getShopId(),order.getShopId()) && "SERVER_CHECKOUT_SNAPSHOT".equals(snapshot.getSource())
                && validFees(snapshot.getGoodsFee(),snapshot.getDiscountFee(),snapshot.getPointsFee(),snapshot.getFreightFee(),snapshot.getPayableFee())) {
            Map<String,Object> fees=new LinkedHashMap<>();
            fees.put("goodsFee",snapshot.getGoodsFee()); fees.put("discountFee",snapshot.getDiscountFee());
            fees.put("pointsFee",snapshot.getPointsFee()); fees.put("freightFee",snapshot.getFreightFee()); fees.put("payableFee",snapshot.getPayableFee());
            target.setFees(fees);
            var lines=checkout.getOrderItemSettlementSnapshots(order.getOrderId(),userId);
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
                            || !Objects.equals(line.getQuoteId(),snapshot.getQuoteId()) || !"SERVER_CHECKOUT_SNAPSHOT".equals(line.getSource())
                            || !Objects.equals(line.getQuantity(),item.getCount()) || line.getGrossGoodsFee()==null || line.getPaidGoodsFee()==null
                            || line.getGrossGoodsFee()<0 || line.getGrossGoodsFee()>1_000_000_000_000L || line.getPaidGoodsFee()<0 || line.getPaidGoodsFee()>line.getGrossGoodsFee()) break;
                    gross+=line.getGrossGoodsFee();net+=line.getPaidGoodsFee();
                    allocations.add(new com.mall4j.cloud.order.vo.app.OrderAllocationSnapshotVO(line.getOrderItemId().toString(),item.getSkuId().toString(),
                            line.getGrossGoodsFee(),snapshot.getDiscountFee()==0 ? 0L : null,snapshot.getDiscountFee()==0 ? 0L : null,
                            snapshot.getPointsFee()==0 ? 0L : null,line.getPaidGoodsFee(),null,"未记录的逐行优惠类别、积分或奖励保持null，不代表已发放奖励"));
                }
                if(allocations.size()==orderItems.size() && gross==snapshot.getGoodsFee() && net+snapshot.getFreightFee()==snapshot.getPayableFee())
                    target.setAllocations(allocations);
            }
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
