package com.mall4j.cloud.product.vo.consumer;

public class ReviewSummaryVO {
    private Integer count;
    private Double averageRating;
    public ReviewSummaryVO() { }
    public ReviewSummaryVO(Integer count, Double averageRating) { this.count = count; this.averageRating = averageRating; }
    public Integer getCount() { return count; }
    public void setCount(Integer count) { this.count = count; }
    public Double getAverageRating() { return averageRating; }
    public void setAverageRating(Double averageRating) { this.averageRating = averageRating; }
}
