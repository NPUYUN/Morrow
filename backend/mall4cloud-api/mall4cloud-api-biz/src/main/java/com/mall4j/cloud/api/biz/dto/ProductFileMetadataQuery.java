package com.mall4j.cloud.api.biz.dto;

import java.util.List;

public class ProductFileMetadataQuery {
    private Long shopId;
    private List<Long> fileIds;
    public Long getShopId() { return shopId; }
    public void setShopId(Long shopId) { this.shopId = shopId; }
    public List<Long> getFileIds() { return fileIds; }
    public void setFileIds(List<Long> fileIds) { this.fileIds = fileIds; }
}
