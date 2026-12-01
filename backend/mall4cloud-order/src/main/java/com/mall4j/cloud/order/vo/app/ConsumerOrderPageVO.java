package com.mall4j.cloud.order.vo.app;

import java.util.List;

/** v1 paging envelope used by both filtered and unfiltered consumer order lists. */
public class ConsumerOrderPageVO<T> {
    private List<T> list;
    private long total;
    private long pages;
    private int pageNum;
    private int pageSize;

    public ConsumerOrderPageVO() { }

    public ConsumerOrderPageVO(List<T> list, long total, long pages, int pageNum, int pageSize) {
        this.list = list;
        this.total = total;
        this.pages = pages;
        this.pageNum = pageNum;
        this.pageSize = pageSize;
    }

    public List<T> getList() { return list; }
    public void setList(List<T> list) { this.list = list; }
    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
    public long getPages() { return pages; }
    public void setPages(long pages) { this.pages = pages; }
    public int getPageNum() { return pageNum; }
    public void setPageNum(int pageNum) { this.pageNum = pageNum; }
    public int getPageSize() { return pageSize; }
    public void setPageSize(int pageSize) { this.pageSize = pageSize; }
}
