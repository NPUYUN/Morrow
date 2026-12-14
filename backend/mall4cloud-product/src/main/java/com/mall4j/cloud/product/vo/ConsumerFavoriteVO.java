package com.mall4j.cloud.product.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public final class ConsumerFavoriteVO {
    private ConsumerFavoriteVO() { }

    public record Result(String spuId, boolean selected) { }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Card(String spuId, String spuName, String shopId, String shopName, long priceFee,
                       long marketPriceFee, String mainImgUrl, boolean hasStock, int saleNum,
                       String saleStatus, String categoryId, String unavailableReason) { }

    public record Page(List<Card> list, long total, long pages, int pageNum, int pageSize) { }
}
