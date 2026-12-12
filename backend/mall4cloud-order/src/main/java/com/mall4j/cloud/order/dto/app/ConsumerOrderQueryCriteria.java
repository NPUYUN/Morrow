package com.mall4j.cloud.order.dto.app;

/** Normalized query shared unchanged by the total and page selects. */
public final class ConsumerOrderQueryCriteria {
    private final Long userId;
    private final Integer status;
    private final Long orderId;
    private final String spuName;
    private final long offset;
    private final int pageSize;

    public ConsumerOrderQueryCriteria(Long userId, Integer status, Long orderId, String spuName,
                                      long offset, int pageSize) {
        this.userId = userId;
        this.status = status;
        this.orderId = orderId;
        this.spuName = spuName;
        this.offset = offset;
        this.pageSize = pageSize;
    }

    public Long getUserId() { return userId; }
    public Integer getStatus() { return status; }
    public Long getOrderId() { return orderId; }
    public String getSpuName() { return spuName; }
    public long getOffset() { return offset; }
    public int getPageSize() { return pageSize; }
}
