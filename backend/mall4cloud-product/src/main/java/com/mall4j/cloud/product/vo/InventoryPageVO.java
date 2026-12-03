package com.mall4j.cloud.product.vo;

import java.util.List;

public class InventoryPageVO<T> {
    private List<T> list;
    private Long total;
    private Integer pages;
    private Integer pageNum;
    private Integer pageSize;

    public InventoryPageVO() { }
    public InventoryPageVO(List<T> list, long total, int pageNum, int pageSize) {
        this.list = list; this.total = total; this.pageNum = pageNum; this.pageSize = pageSize;
        this.pages = (int) ((total + pageSize - 1L) / pageSize);
    }
    public List<T> getList() { return list; }
    public void setList(List<T> list) { this.list = list; }
    public Long getTotal() { return total; }
    public void setTotal(Long total) { this.total = total; }
    public Integer getPages() { return pages; }
    public void setPages(Integer pages) { this.pages = pages; }
    public Integer getPageNum() { return pageNum; }
    public void setPageNum(Integer pageNum) { this.pageNum = pageNum; }
    public Integer getPageSize() { return pageSize; }
    public void setPageSize(Integer pageSize) { this.pageSize = pageSize; }
}
