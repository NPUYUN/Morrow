package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = false)
public class AftersaleApplyRequest extends StrictCheckoutRequest {
    @JsonDeserialize(using = StrictStringValueDeserializer.class)
    private String orderId;
    private List<Line> items;
    @JsonDeserialize(using = StrictStringValueDeserializer.class)
    private String type;
    @JsonDeserialize(using = StrictStringValueDeserializer.class)
    private String reasonCode;
    @JsonDeserialize(using = StrictStringValueDeserializer.class)
    private String description;
    @JsonDeserialize(using = StrictIntegerLongDeserializer.class)
    private Long refundFreightFee;
    @JsonDeserialize(contentUsing = StrictStringValueDeserializer.class)
    private List<String> evidenceFileIds;
    @JsonDeserialize(using = StrictIntegerIntDeserializer.class)
    private Integer version;

    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }
    public List<Line> getItems() { return items; }
    public void setItems(List<Line> items) { this.items = items; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getReasonCode() { return reasonCode; }
    public void setReasonCode(String reasonCode) { this.reasonCode = reasonCode; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Long getRefundFreightFee() { return refundFreightFee; }
    public void setRefundFreightFee(Long refundFreightFee) { this.refundFreightFee = refundFreightFee; }
    public List<String> getEvidenceFileIds() { return evidenceFileIds; }
    public void setEvidenceFileIds(List<String> evidenceFileIds) { this.evidenceFileIds = evidenceFileIds; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public static class Line extends StrictCheckoutRequest {
        @JsonDeserialize(using = StrictStringValueDeserializer.class)
        private String orderItemId;
        @JsonDeserialize(using = StrictIntegerIntDeserializer.class)
        private Integer quantity;
        @JsonDeserialize(using = StrictIntegerLongDeserializer.class)
        private Long refundGoodsFee;
        public String getOrderItemId() { return orderItemId; }
        public void setOrderItemId(String orderItemId) { this.orderItemId = orderItemId; }
        public Integer getQuantity() { return quantity; }
        public void setQuantity(Integer quantity) { this.quantity = quantity; }
        public Long getRefundGoodsFee() { return refundGoodsFee; }
        public void setRefundGoodsFee(Long refundGoodsFee) { this.refundGoodsFee = refundGoodsFee; }
    }
}
