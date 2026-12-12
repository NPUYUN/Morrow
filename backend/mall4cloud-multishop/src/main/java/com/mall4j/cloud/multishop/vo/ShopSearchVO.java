package com.mall4j.cloud.multishop.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ShopSearchVO(String shopId, String shopName, String logoUrl, String description,
                           String businessStatus, List<?> categories, List<?> banners,
                           String notice, String serviceContact) {
    public record Page(List<ShopSearchVO> list, long total, long pages, int pageNum, int pageSize) { }
}
