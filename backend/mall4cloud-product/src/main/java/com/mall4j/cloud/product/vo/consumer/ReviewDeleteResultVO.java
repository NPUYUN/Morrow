package com.mall4j.cloud.product.vo.consumer;

/** Minimal acknowledgement for a versioned, logically deleted consumer review. */
public class ReviewDeleteResultVO {
    private String reviewId;
    private boolean deleted;
    private Integer version;

    public ReviewDeleteResultVO() {
    }

    public ReviewDeleteResultVO(String reviewId, boolean deleted, Integer version) {
        this.reviewId = reviewId;
        this.deleted = deleted;
        this.version = version;
    }

    public String getReviewId() {
        return reviewId;
    }

    public void setReviewId(String reviewId) {
        this.reviewId = reviewId;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public void setDeleted(boolean deleted) {
        this.deleted = deleted;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }
}
