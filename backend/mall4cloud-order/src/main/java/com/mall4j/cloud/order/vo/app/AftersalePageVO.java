package com.mall4j.cloud.order.vo.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public class AftersalePageVO {
    private List<AftersaleVO> list;
    private Long total;
    private Long pages;
    private Integer pageNum;
    private Integer pageSize;
    public List<AftersaleVO> getList() { return list; }
    public void setList(List<AftersaleVO> list) { this.list = list; }
    public Long getTotal() { return total; }
    public void setTotal(Long total) { this.total = total; }
    public Long getPages() { return pages; }
    public void setPages(Long pages) { this.pages = pages; }
    public Integer getPageNum() { return pageNum; }
    public void setPageNum(Integer pageNum) { this.pageNum = pageNum; }
    public Integer getPageSize() { return pageSize; }
    public void setPageSize(Integer pageSize) { this.pageSize = pageSize; }
}
