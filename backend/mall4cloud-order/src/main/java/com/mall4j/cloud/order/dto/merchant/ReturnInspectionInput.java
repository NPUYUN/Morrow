package com.mall4j.cloud.order.dto.merchant;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.order.dto.app.StrictCheckoutRequest;
import com.mall4j.cloud.order.dto.app.StrictBooleanDeserializer;
import com.mall4j.cloud.order.dto.app.StrictIntegerIntDeserializer;
import com.mall4j.cloud.order.dto.app.StrictStringValueDeserializer;
import java.util.List;

public class ReturnInspectionInput extends StrictCheckoutRequest {
    @JsonDeserialize(using=StrictBooleanDeserializer.class) private Boolean received;
    @JsonDeserialize(using=StrictBooleanDeserializer.class) private Boolean resellable;
    private List<Line> receivedQuantities;
    @JsonDeserialize(contentUsing=StrictStringValueDeserializer.class) private List<String> evidenceFileIds;
    @JsonDeserialize(using=StrictStringValueDeserializer.class) private String remark;
    @JsonDeserialize(using=StrictIntegerIntDeserializer.class) private Integer version;
    public Boolean getReceived(){return received;} public void setReceived(Boolean v){received=v;}
    public Boolean getResellable(){return resellable;} public void setResellable(Boolean v){resellable=v;}
    public List<Line> getReceivedQuantities(){return receivedQuantities;} public void setReceivedQuantities(List<Line> v){receivedQuantities=v;}
    public List<String> getEvidenceFileIds(){return evidenceFileIds;} public void setEvidenceFileIds(List<String> v){evidenceFileIds=v;}
    public String getRemark(){return remark;} public void setRemark(String v){remark=v;}
    public Integer getVersion(){return version;} public void setVersion(Integer v){version=v;}
    public static class Line extends StrictCheckoutRequest {
        @JsonDeserialize(using=StrictStringValueDeserializer.class) private String orderItemId;
        @JsonDeserialize(using=StrictIntegerIntDeserializer.class) private Integer quantity;
        @JsonDeserialize(using=StrictIntegerIntDeserializer.class) private Integer resellableQuantity;
        public String getOrderItemId(){return orderItemId;} public void setOrderItemId(String v){orderItemId=v;}
        public Integer getQuantity(){return quantity;} public void setQuantity(Integer v){quantity=v;}
        public Integer getResellableQuantity(){return resellableQuantity;} public void setResellableQuantity(Integer v){resellableQuantity=v;}
    }
}
