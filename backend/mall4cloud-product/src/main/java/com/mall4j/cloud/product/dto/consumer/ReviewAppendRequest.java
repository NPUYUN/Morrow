package com.mall4j.cloud.product.dto.consumer;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.dto.StrictProductRequest;
import com.mall4j.cloud.product.util.StrictIdStringDeserializer;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;
import com.mall4j.cloud.product.util.StrictStringDeserializer;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public class ReviewAppendRequest extends StrictProductRequest {
    @NotBlank @JsonDeserialize(using=StrictStringDeserializer.class)
    private String content;
    @NotNull @Size(max=9) @JsonDeserialize(contentUsing=StrictIdStringDeserializer.class)
    private List<@NotBlank @Size(max=19) @Pattern(regexp="^[1-9][0-9]{0,18}$") String> imageFileIds;
    @NotNull @Min(1) @JsonDeserialize(using=StrictIntegerDeserializer.class)
    private Integer version;

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public List<String> getImageFileIds() { return imageFileIds; }
    public void setImageFileIds(List<String> imageFileIds) { this.imageFileIds = imageFileIds; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
