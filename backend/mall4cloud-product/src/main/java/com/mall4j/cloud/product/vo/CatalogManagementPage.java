package com.mall4j.cloud.product.vo;

import com.mall4j.cloud.common.database.vo.PageVO;

/** Explicit API v1 pagination envelope without changing legacy internal PageVO users. */
public class CatalogManagementPage<T> extends PageVO<T> {
    private Integer pageNum;
    private Integer pageSize;
    public Integer getPageNum() { return pageNum; }
    public void setPageNum(Integer pageNum) { this.pageNum = pageNum; }
    public Integer getPageSize() { return pageSize; }
    public void setPageSize(Integer pageSize) { this.pageSize = pageSize; }
}
