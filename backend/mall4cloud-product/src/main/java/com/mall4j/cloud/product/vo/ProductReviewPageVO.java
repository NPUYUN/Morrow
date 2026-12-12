package com.mall4j.cloud.product.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public class ProductReviewPageVO<T> {
    private List<T> list;
    private long total;
    private long pages;
    private int pageNum;
    private int pageSize;
    public ProductReviewPageVO(List<T> list, long total, int pageNum, int pageSize) {
        this.list = list; this.total = total; this.pageNum = pageNum; this.pageSize = pageSize;
        this.pages = total == 0 ? 0 : (total + pageSize - 1) / pageSize;
    }
    public List<T> getList() { return list; }
    public long getTotal() { return total; }
    public long getPages() { return pages; }
    public int getPageNum() { return pageNum; }
    public int getPageSize() { return pageSize; }
}
