package com.mall4j.cloud.product.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.mall4j.cloud.product.util.StrictBooleanDeserializer;
import com.mall4j.cloud.product.util.StrictCatalogIdDeserializer;
import com.mall4j.cloud.product.util.StrictIntegerDeserializer;
import com.mall4j.cloud.product.util.StrictStringDeserializer;
import java.util.List;

/** The management form contract; ownership and category depth are server-derived. */
public final class CatalogManagementWrite {
    private CatalogManagementWrite() { }

    public record Category(
            @JsonDeserialize(using=StrictCatalogIdDeserializer.class) Long categoryId,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer version,
            @JsonDeserialize(using=StrictStringDeserializer.class) String scope,
            @JsonDeserialize(using=StrictStringDeserializer.class) String name,
            @JsonDeserialize(using=StrictCatalogIdDeserializer.class) Long parentId,
            @JsonDeserialize(using=StrictCatalogIdDeserializer.class) Long imgFileId,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer seq,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer status) { }
    public record Attribute(
            @JsonDeserialize(using=StrictCatalogIdDeserializer.class) Long attrId,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer version,
            @JsonDeserialize(using=StrictStringDeserializer.class) String name,
            @JsonDeserialize(using=StrictStringDeserializer.class) String type,
            @JsonDeserialize(contentUsing=StrictStringDeserializer.class) List<String> values,
            @JsonDeserialize(using=StrictBooleanDeserializer.class) Boolean searchable,
            @JsonDeserialize(contentUsing=StrictCatalogIdDeserializer.class) List<Long> categoryIds,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer status) { }
    public record Brand(
            @JsonDeserialize(using=StrictCatalogIdDeserializer.class) Long brandId,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer version,
            @JsonDeserialize(using=StrictStringDeserializer.class) String name,
            @JsonDeserialize(using=StrictStringDeserializer.class) String firstLetter,
            @JsonDeserialize(using=StrictCatalogIdDeserializer.class) Long logoFileId,
            @JsonDeserialize(contentUsing=StrictCatalogIdDeserializer.class) List<Long> categoryIds,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer seq,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer status) { }
    public record State(
            @JsonDeserialize(using=StrictCatalogIdDeserializer.class) Long categoryId,
            @JsonDeserialize(using=StrictCatalogIdDeserializer.class) Long brandId,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer version,
            @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer status) { }
}
