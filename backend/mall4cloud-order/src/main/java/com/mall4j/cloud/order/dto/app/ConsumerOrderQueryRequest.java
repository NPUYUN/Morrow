package com.mall4j.cloud.order.dto.app;

/** Public filters for the consumer's MySQL backed order page. */
public class ConsumerOrderQueryRequest {
    // Keep raw query values so malformed, fractional, blank, and overflowing inputs
    // can be returned as contract VALIDATION_FAILED instead of failing model binding.
    private String pageNum;
    private String pageSize;
    private String status;
    private String spuName;
    private String keyword;

    public String getPageNum() { return pageNum; }
    public void setPageNum(String pageNum) { this.pageNum = pageNum; }
    public String getPageSize() { return pageSize; }
    public void setPageSize(String pageSize) { this.pageSize = pageSize; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSpuName() { return spuName; }
    public void setSpuName(String spuName) { this.spuName = spuName; }
    public String getKeyword() { return keyword; }
    public void setKeyword(String keyword) { this.keyword = keyword; }
}
