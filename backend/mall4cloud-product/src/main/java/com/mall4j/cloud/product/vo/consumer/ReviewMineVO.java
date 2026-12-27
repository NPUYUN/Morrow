package com.mall4j.cloud.product.vo.consumer;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Frozen ReviewMine projection. It intentionally has no orderId or appendable alias. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ReviewMineVO {
    private Boolean canEdit;
    private List<String> imageFileIds;
    public Boolean getCanEdit(){return canEdit;}
    public void setCanEdit(Boolean value){canEdit=value;}
    public List<String> getImageFileIds(){return imageFileIds;}
    public void setImageFileIds(List<String> value){imageFileIds=value;}
    private String reviewId;
    private String spuId;
    private String nickname;
    private String avatarUrl;
    private Integer rating;
    private Integer logisticsRating;
    private Integer serviceRating;
    private String content;
    private List<String> images;
    private String createdAt;
    private String merchantReply;
    private String appendContent;
    private Integer likeCount;
    private Boolean liked;
    private String orderItemId;
    private String status;
    private String rejectionReason;
    private Boolean rewardEligible;
    private Boolean rewardGranted;
    private Boolean canAppend;
    private String appendDeadline;
    private Integer version;
    private List<String> appendImages;
    private String appendCreatedAt;
    private Boolean anonymous;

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
    public Integer getLogisticsRating() { return logisticsRating; }
    public void setLogisticsRating(Integer logisticsRating) { this.logisticsRating = logisticsRating; }
    public Integer getServiceRating() { return serviceRating; }
    public void setServiceRating(Integer serviceRating) { this.serviceRating = serviceRating; }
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
    public String getOrderItemId() { return orderItemId; }
    public void setOrderItemId(String orderItemId) { this.orderItemId = orderItemId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getRejectionReason() { return rejectionReason; }
    public void setRejectionReason(String rejectionReason) { this.rejectionReason = rejectionReason; }
    public Boolean getRewardEligible() { return rewardEligible; }
    public void setRewardEligible(Boolean rewardEligible) { this.rewardEligible = rewardEligible; }
    public Boolean getRewardGranted() { return rewardGranted; }
    public void setRewardGranted(Boolean rewardGranted) { this.rewardGranted = rewardGranted; }
    public Boolean getCanAppend() { return canAppend; }
    public void setCanAppend(Boolean canAppend) { this.canAppend = canAppend; }
    public String getAppendDeadline() { return appendDeadline; }
    public void setAppendDeadline(String appendDeadline) { this.appendDeadline = appendDeadline; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public List<String> getAppendImages() { return appendImages; }
    public void setAppendImages(List<String> appendImages) { this.appendImages = appendImages; }
    public String getAppendCreatedAt() { return appendCreatedAt; }
    public void setAppendCreatedAt(String appendCreatedAt) { this.appendCreatedAt = appendCreatedAt; }
    public Boolean getAnonymous() { return anonymous; }
    public void setAnonymous(Boolean anonymous) { this.anonymous = anonymous; }
}
