package com.mall4j.cloud.product.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.order.bo.ProductOrderItemReviewStatusBO;
import com.mall4j.cloud.api.rbac.constant.HttpMethodEnum;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.api.product.vo.OrderItemReviewEligibilityVO;
import com.mall4j.cloud.api.user.dto.PointsReviewRewardRequest;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.api.user.feign.UserFeignClient;
import com.mall4j.cloud.api.user.vo.UserApiVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.consumer.ReviewAppendRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewCreateRequest;
import com.mall4j.cloud.product.dto.consumer.ReviewDeleteRequest;
import com.mall4j.cloud.product.dto.ReviewDecisionDTO;
import com.mall4j.cloud.product.dto.consumer.ReviewReplyRequest;
import com.mall4j.cloud.product.mapper.ConsumerReviewMapper;
import com.mall4j.cloud.product.model.ConsumerReview;
import com.mall4j.cloud.product.model.ConsumerReviewImage;
import com.mall4j.cloud.product.model.ConsumerReviewOperation;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import com.mall4j.cloud.product.service.OrderReviewQualificationPort;
import com.mall4j.cloud.product.service.ReviewFileReferencePort;
import com.mall4j.cloud.product.vo.ProductReviewPageVO;
import com.mall4j.cloud.product.vo.consumer.ReviewMineVO;
import com.mall4j.cloud.product.vo.consumer.ReviewDeleteResultVO;
import com.mall4j.cloud.product.vo.consumer.ReviewPublicVO;
import com.mall4j.cloud.product.vo.consumer.ReviewSummaryVO;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service("consumerProductReviewService")
public class ConsumerReviewServiceImpl implements ConsumerReviewService {
    private static final Logger log = LoggerFactory.getLogger(ConsumerReviewServiceImpl.class);
    private static final Pattern ID = Pattern.compile("^[1-9][0-9]{0,18}$");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{16,128}$");
    private static final String LEAF_KEY = "mall4cloud-consumer-review";
    private static final String DEFAULT_SENSITIVE_WORDS = "赌博,诈骗,色情,毒品,枪支,仿冒品";
    private static final DateTimeFormatter UTC = DateTimeFormatter.ISO_INSTANT;

    @Autowired private ConsumerReviewMapper mapper;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SegmentFeignClient segmentFeignClient;
    @Autowired private UserFeignClient userFeignClient;
    @Autowired private PermissionFeignClient permissionFeignClient;
    @Autowired private ObjectProvider<OrderReviewQualificationPort> orderQualificationProvider;
    @Autowired private ObjectProvider<ReviewFileReferencePort> fileReferenceProvider;
    @Autowired(required = false) private PointsFeignClient pointsFeignClient;
    @Value("${morrow.marketing.transactions-enabled:false}") private boolean marketingTransactionsEnabled;
    @Value("${morrow.review.sensitive-words:赌博,诈骗,色情,毒品,枪支,仿冒品}")
    private String sensitiveWords = DEFAULT_SENSITIVE_WORDS;
    private Clock clock = Clock.systemUTC();
    /** Reward facts are keyed by the unique order line, so retries always replay the same grant. */
    static String reviewRewardBusinessKey(long orderItemId) { return "review-reward-" + orderItemId; }
    private boolean grantReviewReward(Long reviewId, Long userId, Long orderItemId) {
        if (!marketingTransactionsEnabled || pointsFeignClient == null || reviewId == null || userId == null || orderItemId == null) return false;
        try {
            ServerResponseEntity<Map<String, Object>> response = pointsFeignClient.grantReviewReward(
                    new PointsReviewRewardRequest(userId, Long.toString(orderItemId), Long.toString(reviewId),
                            reviewRewardBusinessKey(orderItemId)));
            if (response == null || !response.isSuccess()) {
                log.warn("review reward not granted yet reviewId={} orderItemId={} code={}", reviewId, orderItemId,
                        response == null ? "NULL" : response.getCode());
                return false;
            }
            return mapper.markRewardGranted(reviewId) == 1;
        } catch (RuntimeException ex) {
            log.warn("review reward grant will be retried reviewId={} orderItemId={} cause={}", reviewId, orderItemId,
                    ex.getClass().getSimpleName());
            return false;
        }
    }
    /** Compensation scan for approvals whose synchronous reward call was rejected or lost. */
    @Scheduled(fixedDelayString = "${morrow.review.reward-retry-ms:30000}",
            initialDelayString = "${morrow.review.reward-retry-initial-ms:20000}")
    public void retryPendingReviewRewards() {
        if (!marketingTransactionsEnabled || pointsFeignClient == null) return;
        List<ConsumerReview> pending;
        try { pending = mapper.listPendingRewards(); } catch (RuntimeException ex) { log.warn("review reward scan skipped: {}", ex.getClass().getSimpleName()); return; }
        if (pending == null) return;
        for (ConsumerReview row : pending) grantReviewReward(row.getReviewId(), row.getUserId(), row.getOrderItemId());
    }
    @Override
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ReviewPublicVO publicOne(String rawId){
        var review=mapper.getById(parseId(rawId,"reviewId"));
        if(review==null || review.getDeletedAt() != null || !"APPROVED".equals(review.getStatus()))throw ApiV1Exception.rejected("NOT_FOUND");
        return publicReview(review,mainImages(List.of(review.getReviewId())),appendImages(List.of(review.getReviewId())));
    }
    @Override
    @GlobalTransactional(rollbackFor=Exception.class)
    @Transactional(rollbackFor=Exception.class)
    public ReviewMineVO edit(String rawId,com.fasterxml.jackson.databind.JsonNode body){
        long user=requireConsumer(),id=parseId(rawId,"reviewId");
        com.mall4j.cloud.common.util.BusinessInput.fields(body,Set.of("content","imageFileIds","version"),"content","imageFileIds","version");
        if(!body.path("content").isTextual())throw ApiV1Exception.fieldError("VALIDATION_FAILED","content","内容必填");
        String content=body.path("content").textValue();validateContent(content,"content");
        int version=com.mall4j.cloud.common.util.BusinessInput.version(body);
        if(!body.path("imageFileIds").isArray())throw ApiV1Exception.fieldError("VALIDATION_FAILED","imageFileIds","请选择图片");
        List<String> requested=new ArrayList<>();for(var file:body.path("imageFileIds")){if(!file.isTextual())throw ApiV1Exception.rejected("VALIDATION_FAILED");requested.add(file.textValue());}
        var ids=canonicalFileIds(requested);
        var review=mapper.getByIdForUpdate(id);
        if(review==null || !Objects.equals(review.getUserId(),user))throw ApiV1Exception.rejected("NOT_FOUND");
        if (review.getDeletedAt() != null) throw ApiV1Exception.rejected("REVIEW_NOT_ALLOWED");
        assertVersion(review,version);
        if(!Set.of("PENDING","REJECTED").contains(review.getStatus()) || Boolean.TRUE.equals(review.getRewardGranted()) || mapper.hasEverApproved(id))throw ApiV1Exception.rejected("REVIEW_NOT_ALLOWED");
        var previous=mapper.listImages(List.of(id),"MAIN");
        var files=referenceFiles(user,ids,"PRODUCT_REVIEW",id+"-MAIN","review-edit-"+id+"-"+version);
        if(mapper.editMain(id,user,version,content)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        mapper.deleteMainImages(id);insertImages(id,"MAIN",files);
        var removed=previous.stream().map(image->image.getFileId().toString()).filter(file->!ids.contains(file)).toList();
        if(!removed.isEmpty()){
            var port=fileReferenceProvider.getIfAvailable();if(port==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            port.release(user,removed,"PRODUCT_REVIEW",id+"-MAIN");
        }
        if(mapper.insertModerationHistory(id,user,0,"CONSUMER_EDIT",review.getStatus(),"PENDING","消费者编辑未公开评价",null,null,version+1,false,false,LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC))!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return projectMine(mapper.getById(id),clock.instant());
    }
    private void enrichLikes(List<ConsumerReview> reviews){
        if(reviews==null || reviews.isEmpty())return;
        var identity=AuthUserContext.get();Long user=identity!=null && Integer.valueOf(0).equals(identity.getSysType())?identity.getUserId():null;
        var facts=mapper.likeFacts(reviews.stream().map(ConsumerReview::getReviewId).toList(),user);
        if(facts==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        Map<Long,Map<String,Object>> index=new HashMap<>();for(var fact:facts)index.put(((Number)fact.get("reviewId")).longValue(),fact);
        for(var review:reviews){var fact=index.get(review.getReviewId());review.setLikeCount(fact==null?0:((Number)fact.get("likeCount")).intValue());review.setLiked(fact!=null && ((Number)fact.get("liked")).intValue()==1);}
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public ReviewMineVO create(String idempotencyKey, ReviewCreateRequest request) {
        Long userId = requireConsumer();
        validateKey(idempotencyKey);
        validateCreate(request);
        Long orderItemId = parseId(request.getOrderItemId(), "orderItemId");
        List<String> imageIds = canonicalFileIds(request.getImageFileIds());
        String hash = hash(json(request));
        ConsumerReviewOperation operation = beginOperation(userId, "MAIN", idempotencyKey, hash);
        if ("COMPLETED".equals(operation.getStatus())) return replay(operation, userId);

        OrderReviewQualificationPort.Qualification qualification = qualify(userId, orderItemId);
        if (mapper.getByOrderItem(orderItemId, userId) != null) throw ApiV1Exception.rejected("REVIEW_ALREADY_EXISTS");
        Profile profile = profile(userId, Boolean.TRUE.equals(request.getAnonymous()));
        Long reviewId = nextReviewId();
        List<ReviewFileReferencePort.ReadyFile> files = referenceFiles(userId, imageIds,
                "PRODUCT_REVIEW", String.valueOf(reviewId) + "-MAIN", idempotencyKey);

        Instant now = clock.instant();
        ConsumerReview review = new ConsumerReview();
        review.setReviewId(reviewId); review.setOrderItemId(orderItemId); review.setUserId(userId);
        review.setSpuId(qualification.spuId()); review.setShopId(qualification.shopId());
        review.setRating(request.getRating()); review.setLogisticsRating(request.getLogisticsRating());
        review.setServiceRating(request.getServiceRating()); review.setContent(request.getContent());
        review.setAnonymous(Boolean.TRUE.equals(request.getAnonymous())); review.setNickname(profile.nickname());
        review.setAvatarUrl(profile.avatarUrl()); review.setStatus("PENDING"); review.setVersion(1);
        LocalDateTime utcNow = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        review.setCreatedAt(utcNow);
        review.setAppendDeadline(utcNow.plus(Duration.ofDays(30)));
        try {
            if (mapper.insertMain(review) != 1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        } catch (DuplicateKeyException exception) {
            throw ApiV1Exception.rejected("REVIEW_ALREADY_EXISTS");
        }
        insertImages(reviewId, "MAIN", files);
        completeOperation(userId, "MAIN", idempotencyKey, hash, reviewId);
        return mine(mapper.getById(reviewId), mainImages(List.of(reviewId)), appendImages(List.of(reviewId)), clock.instant());
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public ReviewMineVO append(String rawReviewId, String idempotencyKey, ReviewAppendRequest request) {
        Long userId = requireConsumer();
        validateKey(idempotencyKey);
        validateAppend(request);
        Long reviewId = parseId(rawReviewId, "reviewId");
        List<String> imageIds = canonicalFileIds(request.getImageFileIds());
        String hash = hash(reviewId + "|" + json(request));
        ConsumerReviewOperation operation = beginOperation(userId, "APPEND", idempotencyKey, hash);
        if ("COMPLETED".equals(operation.getStatus())) return replay(operation, userId);

        ConsumerReview review = mapper.getByIdForUpdate(reviewId);
        if (review == null || !Objects.equals(userId, review.getUserId())) throw ApiV1Exception.rejected("NOT_FOUND");
        if (review.getDeletedAt() != null) throw ApiV1Exception.rejected("REVIEW_NOT_ALLOWED");
        if (review.getAppendContent() != null) throw ApiV1Exception.rejected("REVIEW_ALREADY_APPENDED");
        if (review.getVersion() == null || !Objects.equals(review.getVersion(), request.getVersion())
                || review.getVersion() == Integer.MAX_VALUE) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        Instant now = clock.instant();
        if (review.getAppendDeadline() == null || now.isAfter(review.getAppendDeadline().toInstant(ZoneOffset.UTC))) {
            throw ApiV1Exception.rejected("APPEND_REVIEW_EXPIRED");
        }
        List<ReviewFileReferencePort.ReadyFile> files = referenceFiles(userId, imageIds,
                "PRODUCT_REVIEW", String.valueOf(reviewId) + "-APPEND", idempotencyKey);
        String previousStatus = review.getStatus();
        if (mapper.append(reviewId, userId, request.getVersion(), request.getContent(),
                LocalDateTime.ofInstant(now, ZoneOffset.UTC)) != 1) {
            throw ApiV1Exception.rejected("REVIEW_ALREADY_APPENDED");
        }
        insertImages(reviewId, "APPEND", files);
        if (mapper.insertModerationHistory(reviewId, userId, SysTypeEnum.ORDINARY.value(),
                "APPEND_SUBMITTED", previousStatus, "PENDING", null, null, null,
                request.getVersion() + 1, Boolean.TRUE.equals(review.getRewardEligible()),
                Boolean.TRUE.equals(review.getRewardGranted()), LocalDateTime.ofInstant(now, ZoneOffset.UTC)) != 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        completeOperation(userId, "APPEND", idempotencyKey, hash, reviewId);
        ConsumerReview updated = mapper.getById(reviewId);
        return mine(updated, mainImages(List.of(reviewId)), appendImages(List.of(reviewId)), clock.instant());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ReviewDeleteResultVO delete(String rawReviewId, ReviewDeleteRequest request) {
        Long userId = requireConsumer();
        Long reviewId = parseId(rawReviewId, "reviewId");
        if (request == null || request.getVersion() == null || request.getVersion() < 1) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "version", "版本必须为正整数");
        }

        ConsumerReview review = mapper.getByIdForUpdate(reviewId);
        if (review == null || !Objects.equals(review.getUserId(), userId)) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
        if (!Set.of("PENDING", "APPROVED", "REJECTED").contains(review.getStatus())) {
            throw ApiV1Exception.rejected("REVIEW_NOT_ALLOWED");
        }
        int expectedVersion = request.getVersion();
        if (review.getDeletedAt() != null) {
            // Both the original request version and the returned version recover the same delete.
            if (Objects.equals(review.getVersion(), expectedVersion)
                    || (expectedVersion < Integer.MAX_VALUE && Objects.equals(review.getVersion(), expectedVersion + 1))) {
                return new ReviewDeleteResultVO(Long.toString(reviewId), true, review.getVersion());
            }
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        if (review.getVersion() == null || !Objects.equals(review.getVersion(), expectedVersion)
                || review.getVersion() == Integer.MAX_VALUE) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }

        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (mapper.softDelete(reviewId, userId, expectedVersion, now) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        if (mapper.insertModerationHistory(reviewId, userId, SysTypeEnum.ORDINARY.value(),
                "CONSUMER_DELETE", review.getStatus(), "DELETED", "消费者删除评价", null, null,
                expectedVersion + 1, Boolean.TRUE.equals(review.getRewardEligible()),
                Boolean.TRUE.equals(review.getRewardGranted()), now) != 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return new ReviewDeleteResultVO(Long.toString(reviewId), true, expectedVersion + 1);
    }

    @Override
    public ProductReviewPageVO<ReviewMineVO> pageMine(int pageNum, int pageSize, String status) {
        Long userId = requireConsumer();
        validatePage(pageNum, pageSize);
        String filter = status == null || status.isBlank() ? null : status;
        if (filter != null && !List.of("PENDING", "APPROVED", "REJECTED").contains(filter)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "status", "评价状态不合法");
        }
        long offset = (long) (pageNum - 1) * pageSize;
        List<ConsumerReview> rows = mapper.listMine(userId, filter, pageSize, offset);
        long total = mapper.countMine(userId, filter);
        List<Long> ids = rows == null ? List.of() : rows.stream().map(ConsumerReview::getReviewId).toList();
        Map<Long, List<String>> main = mainImages(ids);
        Map<Long, List<String>> appended = appendImages(ids);
        List<ReviewMineVO> result = new ArrayList<>();
        if (rows != null) for (ConsumerReview row : rows) result.add(mine(row, main, appended, clock.instant()));
        return new ProductReviewPageVO<>(result, total, pageNum, pageSize);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ProductReviewPageVO<ReviewMineVO> pageMerchant(int pageNum, int pageSize, String keyword, Boolean replied) {
        UserInfoInTokenBO actor = requireMerchant("/m/reviews/page", HttpMethodEnum.GET, "review:read");
        validatePage(pageNum, pageSize);
        String normalizedKeyword = normalizeKeyword(keyword);
        long offset = (long) (pageNum - 1) * pageSize;
        List<ConsumerReview> rows = mapper.listMerchant(actor.getTenantId(), normalizedKeyword, replied, pageSize, offset);
        long total = mapper.countMerchant(actor.getTenantId(), normalizedKeyword, replied);
        return projectMinePage(rows, total, pageNum, pageSize);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReviewMineVO getMerchant(String rawReviewId) {
        Long reviewId = parseId(rawReviewId, "reviewId");
        UserInfoInTokenBO actor = requireMerchant("/m/reviews/" + reviewId,
                HttpMethodEnum.GET, "review:read");
        ConsumerReview review = mapper.getMerchant(reviewId, actor.getTenantId());
        if (review == null || review.getDeletedAt() != null) throw ApiV1Exception.rejected("NOT_FOUND");
        return projectMine(review, clock.instant());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ReviewMineVO replyMerchant(String rawReviewId, String idempotencyKey, ReviewReplyRequest request) {
        Long reviewId = parseId(rawReviewId, "reviewId");
        UserInfoInTokenBO actor = requireMerchant("/m/reviews/" + reviewId + "/reply",
                HttpMethodEnum.POST, "review:reply");
        validateReply(request);
        if (idempotencyKey != null) validateKey(idempotencyKey);

        // Lock and authorize the currently published row before touching an idempotency claim.
        // The same row lock serializes distinct keys and prevents a hidden/pending review from
        // becoming readable through a previously completed merchant reply key.
        ConsumerReview review = mapper.getMerchantForUpdate(reviewId, actor.getTenantId());
        if (review == null || !Objects.equals(review.getShopId(), actor.getTenantId())
                || !"APPROVED".equals(review.getStatus())) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }

        String requestHash = null;
        if (idempotencyKey != null) {
            requestHash = hash(reviewId + "|" + json(request));
            ConsumerReviewOperation operation = beginMerchantReplyOperation(actor.getTenantId(),
                    actor.getUserId(), reviewId, idempotencyKey, requestHash);
            if ("COMPLETED".equals(operation.getStatus())) {
                if (!String.valueOf(reviewId).equals(operation.getResultJson())) {
                    throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                }
                // Replay returns the latest projection that this merchant is still allowed to read.
                // A later reply may have replaced the original text; no write or history is repeated.
                return projectMine(review, clock.instant());
            }
        }

        assertVersion(review, request.getVersion());
        String previousReply = review.getMerchantReply();
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (mapper.reply(reviewId, actor.getTenantId(), request.getVersion(), request.getReply(), actor.getUserId(), now) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        int newVersion = request.getVersion() + 1;
        if (mapper.insertModerationHistory(reviewId, actor.getUserId(), SysTypeEnum.MULTISHOP.value(),
                "MERCHANT_REPLY", review.getStatus(), review.getStatus(), null, previousReply,
                request.getReply(), newVersion, Boolean.TRUE.equals(review.getRewardEligible()),
                Boolean.TRUE.equals(review.getRewardGranted()), now) != 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if (idempotencyKey != null) {
            completeMerchantReplyOperation(actor.getTenantId(), actor.getUserId(), reviewId,
                    idempotencyKey, requestHash);
        }
        return projectMine(mapper.getById(reviewId), clock.instant());
    }

    @Override
    public ProductReviewPageVO<ReviewMineVO> pagePlatform(int pageNum, int pageSize, String keyword, String status) {
        requirePlatform("/p/reviews/page", HttpMethodEnum.GET, "review:audit");
        validatePage(pageNum, pageSize);
        String filter = status == null || status.isBlank() ? "PENDING" : status.trim();
        validateReviewStatus(filter);
        String normalizedKeyword = normalizeKeyword(keyword);
        long offset = (long) (pageNum - 1) * pageSize;
        List<ConsumerReview> rows = mapper.listPlatform(filter, normalizedKeyword, pageSize, offset);
        long total = mapper.countPlatform(filter, normalizedKeyword);
        return projectMinePage(rows, total, pageNum, pageSize);
    }

    @Override
    public ReviewMineVO getPlatform(String rawReviewId) {
        Long reviewId = parseId(rawReviewId, "reviewId");
        requirePlatform("/p/reviews/" + reviewId, HttpMethodEnum.GET, "review:audit");
        ConsumerReview review = mapper.getById(reviewId);
        if (review == null) throw ApiV1Exception.rejected("NOT_FOUND");
        return projectMine(review, clock.instant());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ReviewMineVO audit(String rawReviewId, String idempotencyKey, ReviewDecisionDTO request) {
        Long reviewId = parseId(rawReviewId, "reviewId");
        UserInfoInTokenBO actor = requirePlatform("/p/reviews/" + reviewId + "/review",
                HttpMethodEnum.POST, "review:audit");
        validateKey(idempotencyKey);
        validateDecision(request);
        String hash = hash(reviewId + "|" + json(request));
        ConsumerReviewOperation operation = beginModerationOperation(actor.getUserId(), idempotencyKey, hash);
        if ("COMPLETED".equals(operation.getStatus())) return replayModeration(operation);

        ConsumerReview review = mapper.getByIdForUpdate(reviewId);
        if (review == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (review.getDeletedAt() != null) throw ApiV1Exception.rejected("REVIEW_NOT_ALLOWED");
        assertVersion(review, request.getVersion());
        if (!"PENDING".equals(review.getStatus())) throw ApiV1Exception.rejected("REVIEW_NOT_ALLOWED");
        String previousStatus = review.getStatus();

        List<Long> ids = List.of(reviewId);
        Map<Long, List<String>> main = mainImages(ids);
        Map<Long, List<String>> appended = appendImages(ids);
        boolean wasEligible = Boolean.TRUE.equals(review.getRewardEligible());
        boolean rewardEligible = wasEligible || ("APPROVE".equals(request.getDecision()) && qualifiesForReward(review,
                main.getOrDefault(reviewId, List.of()), appended.getOrDefault(reviewId, List.of())));
        boolean rewardGranted = Boolean.TRUE.equals(review.getRewardGranted());
        String rewardStatus = rewardGranted ? "GRANTED" : rewardEligible ? "ELIGIBLE_PENDING" : "NOT_ELIGIBLE";
        String nextStatus = "APPROVE".equals(request.getDecision()) ? "APPROVED" : "REJECTED";
        String rejectionReason = "REJECTED".equals(nextStatus) ? request.getReason() : null;
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (mapper.audit(reviewId, request.getVersion(), nextStatus, rejectionReason, actor.getUserId(), now,
                rewardEligible, rewardGranted, rewardStatus) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        int newVersion = request.getVersion() + 1;
        if (mapper.insertModerationHistory(reviewId, actor.getUserId(), SysTypeEnum.PLATFORM.value(),
                "PLATFORM_" + nextStatus, previousStatus, nextStatus, request.getReason(), null, null,
                newVersion, rewardEligible, rewardGranted, now) != 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        completeModerationOperation(actor.getUserId(), idempotencyKey, hash, reviewId);
        if ("APPROVE".equals(request.getDecision()) && rewardEligible && !rewardGranted) {
            grantReviewReward(reviewId, review.getUserId(), review.getOrderItemId());
        }
        return projectMine(mapper.getById(reviewId), clock.instant());
    }

    @Override
    // Keep approval state and both image stages in one snapshot. Otherwise a concurrently
    // submitted append can add unreviewed images after the approved row has been selected.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ProductReviewPageVO<ReviewPublicVO> pagePublic(String rawSpuId, int pageNum, int pageSize,
                                                           String sort, Boolean hasImages, String ratingGroup) {
        Long spuId = parseId(rawSpuId, "spuId");
        validatePage(pageNum, pageSize);
        String order = sort == null || sort.isBlank() ? "LATEST" : sort;
        if (!List.of("LATEST", "RATING_DESC", "RATING_ASC").contains(order)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "sort", "评价排序方式不合法");
        }
        if (ratingGroup != null && !Set.of("POSITIVE", "NEUTRAL", "NEGATIVE").contains(ratingGroup)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "ratingGroup", "评价类型不合法");
        }
        long offset = (long) (pageNum - 1) * pageSize;
        List<ConsumerReview> rows = mapper.listPublic(spuId, order, hasImages, ratingGroup, pageSize, offset);
        long total = mapper.countPublic(spuId, hasImages, ratingGroup);
        List<Long> ids = rows == null ? List.of() : rows.stream().map(ConsumerReview::getReviewId).toList();
        Map<Long, List<String>> main = mainImages(ids);
        Map<Long, List<String>> appended = appendImages(ids);
        List<ReviewPublicVO> result = new ArrayList<>();
        enrichLikes(rows);
        if (rows != null) for (ConsumerReview row : rows) result.add(publicReview(row, main, appended));
        return new ProductReviewPageVO<>(result, total, pageNum, pageSize);
    }

    @Override
    public ReviewSummaryVO summary(Long spuId) {
        if (spuId == null || spuId <= 0) throw ApiV1Exception.rejected("NOT_FOUND");
        Map<String, Object> aggregate;
        try { aggregate = mapper.aggregateApproved(spuId); }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (aggregate == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        Object countValue = aggregate.get("review_count");
        Object averageValue = aggregate.get("average_rating");
        if (countValue == null || averageValue == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        long count = ((Number) countValue).longValue();
        if (count < 0 || count > Integer.MAX_VALUE) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        double average = ((Number) averageValue).doubleValue();
        if (!Double.isFinite(average) || average < 0 || average > 5) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return new ReviewSummaryVO((int) count, average);
    }

    @Override
    public List<OrderItemReviewEligibilityVO> eligibilityFacts(Long userId, List<String> rawOrderItemIds) {
        if (userId == null || userId <= 0 || rawOrderItemIds == null || rawOrderItemIds.isEmpty()
                || rawOrderItemIds.size() > 100 || new HashSet<>(rawOrderItemIds).size() != rawOrderItemIds.size()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderItemIds", "订单明细ID需为1至100个且不能重复");
        }
        List<Long> ids = rawOrderItemIds.stream().map(id -> parseId(id, "orderItemIds")).toList();
        List<ConsumerReview> ownRows = mapper.getByOrderItems(userId, ids);
        Map<Long, ConsumerReview> own = ownRows == null ? Map.of() : ownRows.stream()
                .collect(Collectors.toMap(ConsumerReview::getOrderItemId, row -> row, (a, b) -> a));
        List<Long> usedRows = mapper.findExistingOrderItemIds(ids);
        Set<Long> used = usedRows == null ? Set.of() : new HashSet<>(usedRows);
        List<OrderItemReviewEligibilityVO> facts = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            Long orderItemId = ids.get(i);
            ConsumerReview review = own.get(orderItemId);
            OrderItemReviewEligibilityVO fact = new OrderItemReviewEligibilityVO();
            fact.setOrderItemId(rawOrderItemIds.get(i));
            fact.setReviewable(!used.contains(orderItemId));
            fact.setReviewId(review == null ? null : String.valueOf(review.getReviewId()));
            fact.setStatus(review == null ? null : review.getStatus());
            fact.setVersion(review == null ? null : review.getVersion());
            fact.setAppendDeadline(review == null || review.getAppendDeadline() == null
                    ? null : review.getAppendDeadline().toInstant(ZoneOffset.UTC));
            fact.setAppendReviewable(review != null && canAppend(review, clock.instant()));
            // This is a review fact only; order service combines it with completed-order state.
            facts.add(fact);
        }
        return facts;
    }

    @Override
    public List<ProductOrderItemReviewStatusBO> statusFacts(Long userId, List<Long> orderItemIds) {
        if (userId == null || userId <= 0 || orderItemIds == null || orderItemIds.isEmpty()
                || orderItemIds.size() > 100 || new HashSet<>(orderItemIds).size() != orderItemIds.size()
                || orderItemIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderItemIds", "订单明细ID需为1至100个有效且不重复的ID");
        }
        List<ConsumerReview> rows = mapper.getByOrderItems(userId, orderItemIds);
        Map<Long, ConsumerReview> byItem = rows == null ? Map.of() : rows.stream()
                .collect(Collectors.toMap(ConsumerReview::getOrderItemId, row -> row, (a, b) -> a));
        List<ProductOrderItemReviewStatusBO> result = new ArrayList<>();
        for (Long id : orderItemIds) {
            ConsumerReview review = byItem.get(id);
            ProductOrderItemReviewStatusBO state = new ProductOrderItemReviewStatusBO();
            state.setOrderItemId(id);
            state.setHasPrimaryReview(review != null);
            state.setHasAppendReview(review != null && review.getAppendContent() != null);
            state.setPrimaryReviewCreatedAt(review == null || review.getCreatedAt() == null
                    ? null : java.util.Date.from(review.getCreatedAt().toInstant(ZoneOffset.UTC)));
            result.add(state);
        }
        return result;
    }

    private ProductReviewPageVO<ReviewMineVO> projectMinePage(List<ConsumerReview> rows, long total,
                                                               int pageNum, int pageSize) {
        List<Long> ids = rows == null ? List.of() : rows.stream().map(ConsumerReview::getReviewId).toList();
        Map<Long, List<String>> main = mainImages(ids);
        Map<Long, List<String>> appended = appendImages(ids);
        List<ReviewMineVO> result = new ArrayList<>();
        enrichLikes(rows);
        if (rows != null) for (ConsumerReview row : rows) result.add(mine(row, main, appended, clock.instant()));
        return new ProductReviewPageVO<>(result, total, pageNum, pageSize);
    }

    private ReviewMineVO projectMine(ConsumerReview review, Instant now) {
        if (review == null || review.getReviewId() == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        List<Long> ids = List.of(review.getReviewId());
        return mine(review, mainImages(ids), appendImages(ids), now);
    }

    private ConsumerReviewOperation beginModerationOperation(Long actorId, String key, String hash) {
        try { mapper.insertModerationOperation(SysTypeEnum.PLATFORM.value(), actorId, "PLATFORM_AUDIT", key, hash); }
        catch (DuplicateKeyException duplicate) { /* Lock and validate the committed claim below. */ }
        ConsumerReviewOperation operation = mapper.getModerationOperationForUpdate(
                SysTypeEnum.PLATFORM.value(), actorId, "PLATFORM_AUDIT", key);
        if (operation == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!Objects.equals(hash, operation.getRequestHash())) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if ("COMPLETED".equals(operation.getStatus())) return operation;
        if (!"PROCESSING".equals(operation.getStatus())) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return operation;
    }

    private ReviewMineVO replayModeration(ConsumerReviewOperation operation) {
        Long reviewId;
        try { reviewId = Long.parseLong(operation.getResultJson()); }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        return projectMine(mapper.getById(reviewId), clock.instant());
    }

    private void completeModerationOperation(Long actorId, String key, String hash, Long reviewId) {
        if (mapper.completeModerationOperation(SysTypeEnum.PLATFORM.value(), actorId, "PLATFORM_AUDIT",
                key, hash, String.valueOf(reviewId)) != 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    private ConsumerReviewOperation beginMerchantReplyOperation(Long shopId, Long actorId, Long reviewId,
                                                                  String key, String requestHash) {
        boolean created;
        try {
            created = mapper.insertMerchantReplyOperation(shopId, actorId, reviewId, key, requestHash) == 1;
            if (!created) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        } catch (DuplicateKeyException duplicate) {
            created = false;
        }
        ConsumerReviewOperation operation = mapper.getMerchantReplyOperationForUpdate(shopId, actorId, reviewId, key);
        if (operation == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!Objects.equals(requestHash, operation.getRequestHash())) {
            throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        }
        if ("COMPLETED".equals(operation.getStatus())) return operation;
        // A new claim is completed in this same transaction. A committed PROCESSING row indicates
        // an unexpected/incomplete prior write and must not be treated as permission to execute again.
        if (!created || !"PROCESSING".equals(operation.getStatus())) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return operation;
    }

    private void completeMerchantReplyOperation(Long shopId, Long actorId, Long reviewId,
                                                 String key, String requestHash) {
        if (mapper.completeMerchantReplyOperation(shopId, actorId, reviewId, key,
                requestHash, String.valueOf(reviewId)) != 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    private UserInfoInTokenBO requireMerchant(String path, HttpMethodEnum method, String permission) {
        UserInfoInTokenBO actor = AuthUserContext.get();
        if (actor == null || !Objects.equals(actor.getSysType(), SysTypeEnum.MULTISHOP.value())
                || actor.getUserId() == null || actor.getUserId() <= 0
                || actor.getTenantId() == null || actor.getTenantId() <= 0) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        authorizeReview(actor, path, method, permission);
        return actor;
    }

    private UserInfoInTokenBO requirePlatform(String path, HttpMethodEnum method, String permission) {
        UserInfoInTokenBO actor = AuthUserContext.get();
        if (actor == null || !Objects.equals(actor.getSysType(), SysTypeEnum.PLATFORM.value())
                || actor.getUserId() == null || actor.getUserId() <= 0) throw ApiV1Exception.rejected("FORBIDDEN");
        authorizeReview(actor, path, method, permission);
        return actor;
    }

    private void authorizeReview(UserInfoInTokenBO actor, String path, HttpMethodEnum method, String permission) {
        if (permission == null || permission.isBlank()) throw ApiV1Exception.rejected("FORBIDDEN");
        try {
            ServerResponseEntity<Boolean> response = permissionFeignClient.checkPermission(actor.getUserId(),
                    actor.getSysType(), path, actor.getIsAdmin(), actor.getTenantId(), method.value());
            if (response != null && "FORBIDDEN".equals(response.getCode())) throw ApiV1Exception.rejected("FORBIDDEN");
            if (response == null || !response.isSuccess()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if (!Boolean.TRUE.equals(response.getData())) throw ApiV1Exception.rejected("FORBIDDEN");
        } catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private String normalizeKeyword(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        if (value.codePointCount(0, value.length()) > 100) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "keyword", "关键词最多100字");
        }
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private void validateReviewStatus(String status) {
        if (!List.of("PENDING", "APPROVED", "REJECTED").contains(status)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "status", "评价状态不合法");
        }
    }

    private void validateDecision(ReviewDecisionDTO request) {
        if (request == null || request.getVersion() == null || request.getVersion() < 1
                || request.getDecision() == null || !List.of("APPROVE", "REJECT").contains(request.getDecision())
                || request.getReason() == null || request.getReason().codePointCount(0, request.getReason().length()) > 500
                || ("REJECT".equals(request.getDecision()) && request.getReason().isBlank())) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "decision", "审核决定或原因不符合契约");
        }
    }

    private void validateReply(ReviewReplyRequest request) {
        if (request == null || request.getReply() == null || request.getReply().isBlank()
                || request.getReply().codePointCount(0, request.getReply().length()) > 500
                || request.getVersion() == null || request.getVersion() < 1) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "reply", "回复内容或版本不符合契约");
        }
    }

    private void assertVersion(ConsumerReview review, Integer expectedVersion) {
        if (review.getVersion() == null || !Objects.equals(review.getVersion(), expectedVersion)
                || review.getVersion() == Integer.MAX_VALUE) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
    }

    private boolean qualifiesForReward(ConsumerReview review, List<String> main, List<String> appended) {
        return review.getContent() != null && review.getContent().codePointCount(0, review.getContent().length()) >= 20
                || !main.isEmpty()
                || review.getAppendContent() != null
                    && review.getAppendContent().codePointCount(0, review.getAppendContent().length()) >= 20
                || !appended.isEmpty();
    }

    private ConsumerReviewOperation beginOperation(Long userId, String kind, String key, String hash) {
        // A failed duplicate INSERT produces no Seata undo image. INSERT IGNORE could instead
        // capture an existing committed key as this transaction's insert and delete it on rollback.
        try { mapper.insertOperation(userId, kind, key, hash); }
        catch (DuplicateKeyException duplicate) { /* Lock and verify the already persisted claim below. */ }
        ConsumerReviewOperation operation = mapper.getOperationForUpdate(userId, kind, key);
        if (operation == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!Objects.equals(hash, operation.getRequestHash())) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if ("COMPLETED".equals(operation.getStatus())) return operation;
        if (!"PROCESSING".equals(operation.getStatus())) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return operation;
    }

    private ReviewMineVO replay(ConsumerReviewOperation operation, Long userId) {
        Long reviewId;
        try { reviewId = Long.parseLong(operation.getResultJson()); }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        ConsumerReview review = mapper.getById(reviewId);
        if (review == null || !Objects.equals(review.getUserId(), userId)) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        List<Long> ids = List.of(reviewId);
        return mine(review, mainImages(ids), appendImages(ids), clock.instant());
    }

    private void completeOperation(Long userId, String kind, String key, String hash, Long reviewId) {
        if (mapper.completeOperation(userId, kind, key, hash, String.valueOf(reviewId)) != 1) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    private OrderReviewQualificationPort.Qualification qualify(Long userId, Long orderItemId) {
        OrderReviewQualificationPort port = orderQualificationProvider.getIfAvailable();
        if (port == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        OrderReviewQualificationPort.Qualification result;
        try { result = port.findCompletedOwnedOrderItem(userId, orderItemId); }
        catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (result == null || !result.completed() || !Objects.equals(result.userId(), userId)
                || !Objects.equals(result.orderItemId(), orderItemId)) throw ApiV1Exception.rejected("REVIEW_NOT_ALLOWED");
        if (result.spuId() == null || result.spuId() <= 0 || result.shopId() == null || result.shopId() <= 0) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return result;
    }

    private Profile profile(Long userId, boolean anonymous) {
        if (anonymous) return new Profile("匿名用户", null);
        ServerResponseEntity<List<UserApiVO>> response;
        try { response = userFeignClient.getUserByUserIds(List.of(userId)); }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        UserApiVO user = response.getData().stream().filter(Objects::nonNull)
                .filter(item -> Objects.equals(item.getUserId(), userId)).findFirst().orElse(null);
        if (user == null || !Objects.equals(user.getStatus(), 1) || user.getNickName() == null || user.getNickName().isBlank()) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        String nickname = user.getNickName();
        if (nickname.codePointCount(0, nickname.length()) > 20) {
            nickname = nickname.substring(0, nickname.offsetByCodePoints(0, 20));
        }
        return new Profile(nickname, user.getPic());
    }

    private List<ReviewFileReferencePort.ReadyFile> referenceFiles(Long userId, List<String> ids,
                                                                    String referenceType, String referenceId,
                                                                    String idempotencyKey) {
        if (ids.isEmpty()) return List.of();
        ReviewFileReferencePort port = fileReferenceProvider.getIfAvailable();
        if (port == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        List<ReviewFileReferencePort.ReadyFile> files;
        try { files = port.validateAndReference(userId, ids, "REVIEW", referenceType, referenceId, idempotencyKey); }
        catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (files == null || files.size() != ids.size()) throw ApiV1Exception.rejected("FILE_NOT_READY");
        Map<String, ReviewFileReferencePort.ReadyFile> byId = files.stream().filter(Objects::nonNull)
                .collect(Collectors.toMap(ReviewFileReferencePort.ReadyFile::fileId, item -> item, (a, b) -> a));
        for (String id : ids) {
            ReviewFileReferencePort.ReadyFile file = byId.get(id);
            if (file == null || !Objects.equals(file.ownerUserId(), userId) || !"REVIEW".equals(file.scene())
                    || !"READY".equals(file.status())) {
                throw ApiV1Exception.rejected("FILE_NOT_READY");
            }
            if (file.url() == null || file.url().isBlank()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return ids.stream().map(byId::get).toList();
    }

    private void insertImages(Long reviewId, String stage, List<ReviewFileReferencePort.ReadyFile> files) {
        if (files.isEmpty()) return;
        List<ConsumerReviewImage> rows = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            ReviewFileReferencePort.ReadyFile file = files.get(i);
            ConsumerReviewImage row = new ConsumerReviewImage();
            row.setReviewId(reviewId); row.setStage(stage); row.setFileId(file.fileId());
            row.setImageUrl(file.url()); row.setPosition(i);
            rows.add(row);
        }
        if (mapper.insertImages(rows) != rows.size()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
    }

    private Map<Long, List<String>> mainImages(List<Long> ids) { return images(ids, "MAIN"); }
    private Map<Long, List<String>> appendImages(List<Long> ids) { return images(ids, "APPEND"); }
    private Map<Long, List<String>> images(List<Long> ids, String stage) {
        if (ids == null || ids.isEmpty()) return Map.of();
        List<ConsumerReviewImage> rows = mapper.listImages(ids, stage);
        Map<Long, List<String>> result = new HashMap<>();
        if (rows != null) for (ConsumerReviewImage row : rows) {
            result.computeIfAbsent(row.getReviewId(), ignored -> new ArrayList<>()).add(row.getImageUrl());
        }
        return result;
    }

    private ReviewMineVO mine(ConsumerReview review, Map<Long, List<String>> main,
                              Map<Long, List<String>> appended, Instant now) {
        if (review == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        ReviewMineVO result = new ReviewMineVO();
        result.setReviewId(String.valueOf(review.getReviewId())); result.setSpuId(String.valueOf(review.getSpuId()));
        result.setNickname(Boolean.TRUE.equals(review.getAnonymous()) ? "匿名用户" : review.getNickname());
        result.setAvatarUrl(Boolean.TRUE.equals(review.getAnonymous()) ? null : review.getAvatarUrl());
        result.setRating(review.getRating()); result.setContent(review.getContent());
        result.setLogisticsRating(review.getLogisticsRating());
        result.setServiceRating(review.getServiceRating());
        result.setImages(main.getOrDefault(review.getReviewId(), List.of())); result.setCreatedAt(iso(review.getCreatedAt()));
        result.setMerchantReply(review.getMerchantReply()); result.setAppendContent(review.getAppendContent());
        if(review.getLikeCount()==null)enrichLikes(List.of(review));
        result.setLikeCount(review.getLikeCount()); result.setLiked(review.getLiked()); result.setOrderItemId(String.valueOf(review.getOrderItemId()));
        result.setStatus(review.getStatus()); result.setRejectionReason(review.getRejectionReason());
        boolean qualifies = qualifiesForReward(review, main.getOrDefault(review.getReviewId(), List.of()),
                appended.getOrDefault(review.getReviewId(), List.of()));
        result.setRewardEligible(review.getRewardEligible() == null
                ? "APPROVED".equals(review.getStatus()) && qualifies : review.getRewardEligible());
        result.setRewardGranted(Boolean.TRUE.equals(review.getRewardGranted()));
        result.setCanAppend(canAppend(review, now)); result.setAppendDeadline(iso(review.getAppendDeadline()));
        result.setVersion(review.getVersion()); result.setAppendImages(appended.getOrDefault(review.getReviewId(), List.of()));
        var identity=AuthUserContext.get();
        boolean canEdit=identity!=null && Integer.valueOf(0).equals(identity.getSysType()) && Objects.equals(identity.getUserId(),review.getUserId())
                && Set.of("PENDING","REJECTED").contains(review.getStatus()) && !Boolean.TRUE.equals(review.getRewardGranted()) && !mapper.hasEverApproved(review.getReviewId());
        result.setCanEdit(canEdit);
        result.setImageFileIds(canEdit?mapper.listImages(List.of(review.getReviewId()),"MAIN").stream().map(image->image.getFileId().toString()).toList():List.of());
        result.setAppendCreatedAt(iso(review.getAppendCreatedAt())); result.setAnonymous(review.getAnonymous());
        return result;
    }

    private ReviewPublicVO publicReview(ConsumerReview review, Map<Long, List<String>> main,
                                       Map<Long, List<String>> appended) {
        ReviewPublicVO result = new ReviewPublicVO();
        result.setReviewId(String.valueOf(review.getReviewId())); result.setSpuId(String.valueOf(review.getSpuId()));
        result.setNickname(Boolean.TRUE.equals(review.getAnonymous()) ? "匿名用户" : review.getNickname());
        result.setAvatarUrl(Boolean.TRUE.equals(review.getAnonymous()) ? null : review.getAvatarUrl());
        result.setRating(review.getRating()); result.setContent(review.getContent());
        result.setImages(main.getOrDefault(review.getReviewId(), List.of())); result.setCreatedAt(iso(review.getCreatedAt()));
        result.setMerchantReply(review.getMerchantReply()); result.setAppendContent(review.getAppendContent());
        if(review.getLikeCount()==null)enrichLikes(List.of(review));
        result.setLikeCount(review.getLikeCount()); result.setLiked(review.getLiked());
        result.setAppendImages(appended.getOrDefault(review.getReviewId(), List.of()));
        result.setAppendCreatedAt(iso(review.getAppendCreatedAt()));
        return result;
    }

    private boolean canAppend(ConsumerReview review, Instant now) {
        return review.getAppendContent() == null && review.getAppendDeadline() != null
                && !now.isAfter(review.getAppendDeadline().toInstant(ZoneOffset.UTC));
    }

    private Long nextReviewId() {
        try {
            ServerResponseEntity<Long> response = segmentFeignClient.getSegmentId(LEAF_KEY);
            if (response == null || !response.isSuccess() || response.getData() == null || response.getData() <= 0) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            return response.getData();
        } catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private void validateCreate(ReviewCreateRequest request) {
        if (request == null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "评价内容不能为空");
        parseId(request.getOrderItemId(), "orderItemId");
        if (request.getRating() == null || request.getRating() < 1 || request.getRating() > 5) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "rating", "评分必须为1至5的整数");
        }
        validateOptionalRating(request.getLogisticsRating(), "logisticsRating");
        validateOptionalRating(request.getServiceRating(), "serviceRating");
        validateContent(request.getContent(), "content");
        validateFileIds(request.getImageFileIds());
        if (request.getAnonymous() == null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "anonymous", "匿名选项必填");
    }

    private void validateAppend(ReviewAppendRequest request) {
        if (request == null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "追评内容不能为空");
        validateContent(request.getContent(), "content");
        validateFileIds(request.getImageFileIds());
        if (request.getVersion() == null || request.getVersion() < 1) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "version", "版本必须为正整数");
        }
    }

    @Override
    public boolean checkContent(String content) {
        requireConsumer();
        validateContentLength(content, "content");
        return containsSensitiveWord(content);
    }

    private void validateContentLength(String content, String field) {
        if (content == null || content.isBlank()) throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "内容必填");
        int length = content.codePointCount(0, content.length());
        if (length < 1 || length > 500) throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "内容长度必须为1至500字");
    }

    private void validateContent(String content, String field) {
        validateContentLength(content, field);
        if (containsSensitiveWord(content)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "评价内容包含敏感词，请修改相关表述后重试");
        }
    }

    private boolean containsSensitiveWord(String content) {
        String normalizedContent = normalizeSensitiveText(content);
        String configured = sensitiveWords == null || sensitiveWords.isBlank()
                ? DEFAULT_SENSITIVE_WORDS : sensitiveWords;
        return Arrays.stream(configured.split("[,，;；\\r\\n]+"))
                .map(ConsumerReviewServiceImpl::normalizeSensitiveText)
                .filter(word -> !word.isEmpty())
                .anyMatch(normalizedContent::contains);
    }

    private static String normalizeSensitiveText(String value) {
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder result = new StringBuilder(normalized.length());
        normalized.codePoints().filter(Character::isLetterOrDigit).forEach(result::appendCodePoint);
        return result.toString();
    }

    private void validateOptionalRating(Integer value, String field) {
        if (value != null && (value < 1 || value > 5)) throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "评分必须为1至5的整数");
    }

    private void validateFileIds(List<String> ids) {
        if (ids == null || ids.size() > 9) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "imageFileIds", "图片最多9张");
        if (new HashSet<>(ids).size() != ids.size()) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "imageFileIds", "图片不能重复");
        for (String id : ids) parseId(id, "imageFileIds");
    }

    private List<String> canonicalFileIds(List<String> ids) { validateFileIds(ids); return List.copyOf(ids); }

    private void validateKey(String key) {
        if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "Idempotency-Key", "幂等键必须为16至128位字母、数字、下划线或连字符");
        }
    }

    private void validatePage(int pageNum, int pageSize) {
        if (pageNum < 1 || pageNum > 500 || pageSize < 1 || pageSize > 100) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "pageNum", "分页范围为pageNum 1至500、pageSize 1至100");
        }
    }

    private Long parseId(String raw, String field) {
        if (raw == null || !ID.matcher(raw).matches()) throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "必须为正十进制Leaf ID字符串");
        try { return Long.parseLong(raw); }
        catch (NumberFormatException exception) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", field, "超出Leaf ID范围"); }
    }

    private Long requireConsumer() {
        UserInfoInTokenBO identity = AuthUserContext.get();
        if (identity == null || identity.getUserId() == null
                || !Objects.equals(identity.getSysType(), SysTypeEnum.ORDINARY.value())) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        return identity.getUserId();
    }

    private String json(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (JsonProcessingException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte b : digest) result.append(String.format("%02x", b));
            return result.toString();
        } catch (Exception exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private String iso(LocalDateTime value) {
        return value == null ? null : UTC.format(value.toInstant(ZoneOffset.UTC));
    }

    private record Profile(String nickname, String avatarUrl) { }
}
