package com.mall4j.cloud.product.dto.consumer;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.dto.StrictProductRequest;
import com.mall4j.cloud.product.util.StrictIdStringDeserializer;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;
import com.mall4j.cloud.product.util.StrictStringDeserializer;
import com.mall4j.cloud.product.util.StrictBooleanDeserializer;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public class ReviewCreateRequest extends StrictProductRequest {
    @NotBlank @Size(max=19) @Pattern(regexp="^[1-9][0-9]{0,18}$")
    @JsonDeserialize(using=StrictIdStringDeserializer.class)
    private String orderItemId;
    @NotNull @Min(1) @Max(5) @JsonDeserialize(using=StrictIntegerDeserializer.class)
    private Integer rating;
    @Min(1) @Max(5) @JsonDeserialize(using=StrictIntegerDeserializer.class)
    private Integer logisticsRating;
    @Min(1) @Max(5) @JsonDeserialize(using=StrictIntegerDeserializer.class)
    private Integer serviceRating;
    @NotBlank @JsonDeserialize(using=StrictStringDeserializer.class)
    private String content;
    @NotNull @Size(max=9) @JsonDeserialize(contentUsing=StrictIdStringDeserializer.class)
    private List<@NotBlank @Size(max=19) @Pattern(regexp="^[1-9][0-9]{0,18}$") String> imageFileIds;
    @NotNull @JsonDeserialize(using=StrictBooleanDeserializer.class) private Boolean anonymous;

    public String getOrderItemId() { return orderItemId; }
    public void setOrderItemId(String orderItemId) { this.orderItemId = orderItemId; }
    public Integer getRating() { return rating; }
    public void setRating(Integer rating) { this.rating = rating; }
    public Integer getLogisticsRating() { return logisticsRating; }
    public void setLogisticsRating(Integer logisticsRating) { this.logisticsRating = logisticsRating; }
    public Integer getServiceRating() { return serviceRating; }
    public void setServiceRating(Integer serviceRating) { this.serviceRating = serviceRating; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public List<String> getImageFileIds() { return imageFileIds; }
    public void setImageFileIds(List<String> imageFileIds) { this.imageFileIds = imageFileIds; }
    public Boolean getAnonymous() { return anonymous; }
    public void setAnonymous(Boolean anonymous) { this.anonymous = anonymous; }
}
