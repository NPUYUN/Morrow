package com.mall4j.cloud.product.model;

public class ConsumerReviewImage {
    private Long reviewId;
    private String stage;
    private String fileId;
    private String imageUrl;
    private Integer position;
    public Long getReviewId() { return reviewId; }
    public void setReviewId(Long reviewId) { this.reviewId = reviewId; }
    public String getStage() { return stage; }
    public void setStage(String stage) { this.stage = stage; }
    public String getFileId() { return fileId; }
    public void setFileId(String fileId) { this.fileId = fileId; }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
    public Integer getPosition() { return position; }
    public void setPosition(Integer position) { this.position = position; }
}
