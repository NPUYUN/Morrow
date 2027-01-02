package com.mall4j.cloud.order.dto.merchant;

/** Raw query values are kept as strings so malformed integers and timestamps can use v1 errors. */
public class MerchantOrderQueryRequest {
    private String pageNum;
    private String pageSize;
    private String keyword;
    private String status;
    private String orderId;
    private String recipientName;
    private String recipientPhone;
    private String recipientPhoneMatch;
    private String startsAt;
    private String endsAt;

    public String getPageNum() { return pageNum; }
    public void setPageNum(String pageNum) { this.pageNum = pageNum; }
    public String getPageSize() { return pageSize; }
    public void setPageSize(String pageSize) { this.pageSize = pageSize; }
    public String getKeyword() { return keyword; }
    public void setKeyword(String keyword) { this.keyword = keyword; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }
    public String getRecipientName() { return recipientName; }
    public void setRecipientName(String recipientName) { this.recipientName = recipientName; }
    public String getRecipientPhone() { return recipientPhone; }
    public void setRecipientPhone(String recipientPhone) { this.recipientPhone = recipientPhone; }
    public String getRecipientPhoneMatch() { return recipientPhoneMatch; }
    public void setRecipientPhoneMatch(String recipientPhoneMatch) { this.recipientPhoneMatch = recipientPhoneMatch; }
    public String getStartsAt() { return startsAt; }
    public void setStartsAt(String startsAt) { this.startsAt = startsAt; }
    public String getEndsAt() { return endsAt; }
    public void setEndsAt(String endsAt) { this.endsAt = endsAt; }
}
