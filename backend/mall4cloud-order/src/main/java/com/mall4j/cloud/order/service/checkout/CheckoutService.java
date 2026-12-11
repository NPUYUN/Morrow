package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.model.CheckoutSubmissionEntity;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmissionStatusVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmitVO;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteRecoveryVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

@Service
public class CheckoutService {
    private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);
    @Autowired private CheckoutMapper checkoutMapper;
    @Autowired private CheckoutQuoteFactory quoteFactory;
    @Autowired private CheckoutCommitService commitService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ReplacementRecoveryJournal replacementRecovery;

    public CheckoutQuoteVO quote(Long userId, CheckoutQuoteRequest request) {
        return quoteFactory.create(userId, request);
    }

    public CheckoutQuoteVO buyNowQuote(Long userId, BuyNowQuoteRequest request) {
        return quoteFactory.createBuyNow(userId, request);
    }

    public CheckoutSubmitVO submit(Long userId, String quoteId, String idempotencyKey) {
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9_-]{16,128}")) {
            throw new CheckoutException("IDEMPOTENCY_KEY_REQUIRED", "请提供有效的 Idempotency-Key");
        }
        String digest = sha256("POST\n/mall4cloud_order/a/checkout/submit\n{\"quoteId\":\"" + quoteId + "\"}");
        CheckoutSubmissionEntity existing = checkoutMapper.getSubmission(userId, idempotencyKey);
        if (existing != null) {
            if (!digest.equals(existing.getRequestDigest()) || !quoteId.equals(existing.getQuoteId())) {
                throw new CheckoutException("IDEMPOTENCY_CONFLICT", "Idempotency-Key 已用于不同的提交请求");
            }
            if (!"PROCESSING".equals(existing.getStatus())) return replay(existing);
            return resumeProcessing(userId, quoteId, idempotencyKey);
        }

        CheckoutQuoteEntity quote = checkoutMapper.getQuote(quoteId, userId);
        if (quote == null) throw new CheckoutException("QUOTE_NOT_FOUND", "报价不存在或不属于当前用户");
        CheckoutSubmissionEntity quoteSubmission = checkoutMapper.getSubmissionByQuote(userId, quoteId);
        if (quoteSubmission != null) {
            if (!digest.equals(quoteSubmission.getRequestDigest())) {
                throw new CheckoutException("IDEMPOTENCY_CONFLICT", "该报价已绑定到其他提交请求");
            }
            throw new CheckoutException("IDEMPOTENCY_CONFLICT", "该报价已使用其他 Idempotency-Key 提交");
        }

        CheckoutSubmissionEntity claim = new CheckoutSubmissionEntity();
        claim.setUserId(userId);
        claim.setIdempotencyKey(idempotencyKey);
        claim.setRequestDigest(digest);
        claim.setQuoteId(quoteId);
        int inserted = checkoutMapper.insertSubmissionIgnore(claim);
        if (inserted == 0) {
            CheckoutSubmissionEntity racedByKey = checkoutMapper.getSubmission(userId, idempotencyKey);
            if (racedByKey != null) {
                if (!digest.equals(racedByKey.getRequestDigest()) || !quoteId.equals(racedByKey.getQuoteId())) {
                    throw new CheckoutException("IDEMPOTENCY_CONFLICT", "Idempotency-Key 已用于不同的提交请求");
                }
                if (!"PROCESSING".equals(racedByKey.getStatus())) return replay(racedByKey);
                return resumeProcessing(userId, quoteId, idempotencyKey);
            }
            if (checkoutMapper.getSubmissionByQuote(userId, quoteId) != null) {
                throw new CheckoutException("IDEMPOTENCY_CONFLICT", "该报价已使用其他 Idempotency-Key 提交");
            }
            throw new CheckoutException("REQUEST_IN_PROGRESS", "提交正在建立，请使用相同 Idempotency-Key 查询或重试");
        }
        return executeCommit(userId, quoteId, idempotencyKey, quote);
    }

    public CheckoutQuoteRecoveryVO quoteRecovery(Long userId, String quoteId) {
        CheckoutQuoteEntity quote = checkoutMapper.getQuote(quoteId, userId);
        if (quote == null) throw new CheckoutException("QUOTE_NOT_FOUND", "报价不存在或不属于当前账号");
        CheckoutSubmissionEntity submission = checkoutMapper.getSubmissionByQuote(userId, quoteId);
        if (submission != null) {
            if ("COMPLETED".equals(submission.getStatus())) {
                try {
                    CheckoutSubmitVO trade = objectMapper.readValue(submission.getResultJson(), CheckoutSubmitVO.class);
                    return new CheckoutQuoteRecoveryVO(null, "SUBMITTED", trade);
                } catch (Exception ex) {
                    throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "原提交结果正在核验，请稍后重试");
                }
            }
            if ("FAILED".equals(submission.getStatus())) return new CheckoutQuoteRecoveryVO(null, "REJECTED", null);
            return new CheckoutQuoteRecoveryVO(null, "SUBMITTING", null);
        }
        if (quote.getExpiresAtEpochMs() == null || quote.getExpiresAtEpochMs() <= Instant.now().toEpochMilli()) {
            return new CheckoutQuoteRecoveryVO(null, "EXPIRED", null);
        }
        return new CheckoutQuoteRecoveryVO(quoteFactory.toView(quote), "VALID", null);
    }

    public CheckoutSubmissionStatusVO submissionStatus(Long userId, String idempotencyKey) {
        CheckoutSubmissionEntity row = checkoutMapper.getSubmission(userId, idempotencyKey);
        if (row == null) throw new CheckoutException("SUBMISSION_NOT_FOUND", "没有找到该提交记录");
        if ("COMPLETED".equals(row.getStatus())) {
            try {
                return new CheckoutSubmissionStatusVO(row.getStatus(), objectMapper.readValue(row.getResultJson(), CheckoutSubmitVO.class),
                        null, null, null, null);
            } catch (Exception ex) {
                throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "提交结果暂时无法读取，请稍后重试");
            }
        }
        if ("FAILED".equals(row.getStatus())) {
            try {
                StoredFailure failure = objectMapper.readValue(row.getErrorJson(), StoredFailure.class);
                return new CheckoutSubmissionStatusVO(row.getStatus(), null, failure.reason(), failure.message(), failure.data(), null);
            } catch (Exception ex) {
                return new CheckoutSubmissionStatusVO("FAILED", null, "CHECKOUT_INTERNAL_ERROR", "提交失败", null, null);
            }
        }
        return new CheckoutSubmissionStatusVO("PROCESSING", null, null, null, null,
                "/mall4cloud_order/a/checkout/submissions/" + idempotencyKey);
    }

    private CheckoutSubmitVO replay(CheckoutSubmissionEntity row) {
        if ("COMPLETED".equals(row.getStatus())) {
            try { return objectMapper.readValue(row.getResultJson(), CheckoutSubmitVO.class); }
            catch (Exception ex) { throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "原提交结果暂时无法读取，请查询提交状态"); }
        }
        if ("FAILED".equals(row.getStatus())) {
            try {
                StoredFailure failure = objectMapper.readValue(row.getErrorJson(), StoredFailure.class);
                throw new CheckoutException(failure.reason(), failure.message(), failure.data());
            } catch (CheckoutException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "原提交失败，请查询提交状态");
            }
        }
        throw new CheckoutException("REQUEST_IN_PROGRESS", "订单提交处理中，请使用相同 Idempotency-Key 查询或重试");
    }

    private CheckoutSubmitVO resumeProcessing(Long userId, String quoteId, String key) {
        CheckoutQuoteEntity quote = checkoutMapper.getQuote(quoteId, userId);
        if (quote == null) {
            CheckoutSubmissionEntity latest = checkoutMapper.getSubmission(userId, key);
            if (latest != null && "COMPLETED".equals(latest.getStatus())) return replay(latest);
            throw new CheckoutException("REQUEST_IN_PROGRESS", "提交记录仍在核验，请稍后使用相同 Idempotency-Key 查询");
        }
        return executeCommit(userId, quoteId, key, quote);
    }

    private CheckoutSubmitVO executeCommit(Long userId, String quoteId, String key, CheckoutQuoteEntity quote) {
        try {
            var snapshot=quoteFactory.readSnapshot(quote.getSnapshotJson());
            if("REPLACEMENT".equals(snapshot.quoteType()))replacementRecovery.accept(userId,key,quote,snapshot);
            return commitService.commit(userId, quoteId, key);
        } catch (Exception ex) {
            CheckoutException rejection = wrappedCheckoutRejection(ex);
            if (rejection != null) {
                CheckoutSubmissionEntity latest = checkoutMapper.getSubmission(userId, key);
                if (latest != null && "COMPLETED".equals(latest.getStatus())) return replay(latest);
                if (replacementRecovery.prepared(quoteId) || !isDefinitiveRejection(rejection)) {
                    throw new CheckoutException("REQUEST_IN_PROGRESS", "提交结果正在核验，请使用相同 Idempotency-Key 查询或重试");
                }
                CheckoutException stored = refreshIfNeeded(userId, quote, rejection);
                persistFailure(userId, key, stored);
                throw stored;
            }
            // The order transaction may have committed before a timeout or connection failure.
            // Keep PROCESSING so a same-key retry can reconcile against the quote CAS/result row.
            log.error("Checkout submit requires same-key recovery; quoteId={}", quote.getQuoteId(), ex);
            CheckoutSubmissionEntity latest = checkoutMapper.getSubmission(userId, key);
            if (latest != null && "COMPLETED".equals(latest.getStatus())) return replay(latest);
            throw new CheckoutException("REQUEST_IN_PROGRESS", "提交结果暂时无法确认，请使用相同 Idempotency-Key 查询或重试");
        }
    }

    private CheckoutException wrappedCheckoutRejection(Throwable failure) {
        java.util.Set<Throwable> visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (int depth = 0; failure != null && depth < 16 && visited.add(failure); depth++) {
            if (failure instanceof CheckoutException business) return business;
            // Seata's invocation adapter is transparent; transport, persistence and
            // domain exceptions are not evidence that a submission was rejected.
            if (failure.getClass() != RuntimeException.class
                    && !(failure instanceof java.lang.reflect.InvocationTargetException)
                    && !(failure instanceof java.lang.reflect.UndeclaredThrowableException)) return null;
            failure = failure.getCause();
        }
        return null;
    }

    private boolean isDefinitiveRejection(CheckoutException ex) {
        return switch (ex.getReason()) {
            case "QUOTE_NOT_FOUND", "NOT_FOUND", "QUOTE_EXPIRED", "PRICE_CHANGED", "OUT_OF_STOCK", "PRODUCT_UNAVAILABLE",
                    "ADDRESS_REQUIRED", "COUPON_UNAVAILABLE", "COUPON_SELECTION_CONFLICT", "POINTS_UNAVAILABLE",
                    "INVALID_POINTS", "INVOICE_FIELD_INVALID", "INVOICE_TYPE_INVALID", "INVOICE_INVALID",
                    "CART_ITEM_INVALID", "INVALID_QUOTE_TYPE", "AMOUNT_OVERFLOW", "IDEMPOTENCY_CONFLICT" -> true;
            default -> false;
        };
    }

    private CheckoutException refreshIfNeeded(Long userId, CheckoutQuoteEntity quote, CheckoutException failure) {
        if (!"QUOTE_EXPIRED".equals(failure.getReason()) && !"PRICE_CHANGED".equals(failure.getReason())) return failure;
        CheckoutQuoteVO latest = null;
        try {
            CheckoutQuoteSnapshot snapshot = quoteFactory.readSnapshot(quote.getSnapshotJson());
            if ("BUY_NOW".equals(snapshot.quoteType())) {
                BuyNowQuoteRequest request = quoteFactory.readBuyNowRequest(quote.getRequestJson());
                latest = quoteFactory.createBuyNow(userId, request);
            } else if (snapshot.quoteType() == null || "CART".equals(snapshot.quoteType())) {
                CheckoutQuoteRequest request = quoteFactory.readRequest(quote.getRequestJson());
                latest = quoteFactory.create(userId, request);
            }
        } catch (CheckoutException ignored) {
            // The error response still includes the precise reason; checkout cannot be refreshed
            // when an address or item is no longer valid.
        }
        CheckoutErrorData old = failure.getData();
        CheckoutErrorData data = new CheckoutErrorData(failure.getReason(), old == null ? null : old.skuId(),
                old == null ? null : old.requestedCount(), old == null ? null : old.availableStock(), latest,
                old == null ? null : old.details());
        return new CheckoutException(failure.getReason(), failure.getMessage(), data);
    }

    private void persistFailure(Long userId, String key, CheckoutException failure) {
        try {
            checkoutMapper.failSubmission(userId, key,
                    objectMapper.writeValueAsString(new StoredFailure(failure.getReason(), failure.getMessage(), failure.getData())));
        } catch (Exception ignored) {
            // A failed submission remains queryable as PROCESSING if persistence itself is unavailable.
        }
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record StoredFailure(String reason, String message, CheckoutErrorData data) { }
}
