package com.mall4j.cloud.product.vo.consumer;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Public projection omits userId, orderItemId and all moderation-private fields. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ReviewPublicVO {
    private String reviewId;
    private String spuId;
    private String nickname;
    private String avatarUrl;
    private Integer rating;
    private String content;
    private List<String> images;
    private String createdAt;
    private String merchantReply;
    private String appendContent;
    private Integer likeCount;
    private Boolean liked;
    private List<String> appendImages;
    private String appendCreatedAt;
    public String getReviewId() { return reviewId; }
    public void setReviewId(String reviewId) { this.reviewId = reviewId; }
    public String getSpuId() { return spuId; }
    public void setSpuId(String spuId) { this.spuId = spuId; }
    public String getNickname() { return nickname; }
    public void setNickname(String nickname) { this.nickname = nickname; }
    public String getAvatarUrl() { return avatarUrl; }
    public void setAvatarUrl(String avatarUrl) { this.avatarUrl = avatarUrl; }
    public Integer getRating() { return rating; }
    public void setRating(Integer rating) { this.rating = rating; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public List<String> getImages() { return images; }
    public void setImages(List<String> images) { this.images = images; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getMerchantReply() { return merchantReply; }
    public void setMerchantReply(String merchantReply) { this.merchantReply = merchantReply; }
    public String getAppendContent() { return appendContent; }
    public void setAppendContent(String appendContent) { this.appendContent = appendContent; }
    public Integer getLikeCount() { return likeCount; }
    public void setLikeCount(Integer likeCount) { this.likeCount = likeCount; }
    public Boolean getLiked() { return liked; }
    public void setLiked(Boolean liked) { this.liked = liked; }
    public List<String> getAppendImages() { return appendImages; }
    public void setAppendImages(List<String> appendImages) { this.appendImages = appendImages; }
    public String getAppendCreatedAt() { return appendCreatedAt; }
    public void setAppendCreatedAt(String appendCreatedAt) { this.appendCreatedAt = appendCreatedAt; }
}
