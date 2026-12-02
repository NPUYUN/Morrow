package com.mall4j.cloud.order.vo.app;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public class AftersaleEligibilityVO {
    private String orderId;
    private List<Item> items;
    private Long refundableFreightFee;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String deadline;
    private String serverTime;
    private Integer version;

    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }
    public List<Item> getItems() { return items; }
    public void setItems(List<Item> items) { this.items = items; }
    public Long getRefundableFreightFee() { return refundableFreightFee; }
    public void setRefundableFreightFee(Long refundableFreightFee) { this.refundableFreightFee = refundableFreightFee; }
    public String getDeadline() { return deadline; }
    public void setDeadline(String deadline) { this.deadline = deadline; }
    public String getServerTime() { return serverTime; }
    public void setServerTime(String serverTime) { this.serverTime = serverTime; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Item(String orderItemId, String spuId, String name, String imgUrl,
                       Long refundableFee, Integer refundableQuantity, List<String> allowedTypes,
                       Boolean sevenDayEligible, List<ReasonOption> reasonOptions,
                       String unavailableReason) { }
    public record ReasonOption(String code, String label, Boolean requiresEvidence, Boolean allowRefundFreight) { }
}
