package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.model.CheckoutSubmissionEntity;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmissionStatusVO;
import com.mall4j.cloud.order.vo.app.CheckoutSubmitVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

@Service
public class CheckoutService {
    @Autowired private CheckoutMapper checkoutMapper;
    @Autowired private CheckoutQuoteFactory quoteFactory;
    @Autowired private CheckoutCommitService commitService;
    @Autowired private ObjectMapper objectMapper;

    public CheckoutQuoteVO quote(Long userId, CheckoutQuoteRequest request) {
        return quoteFactory.create(userId, request);
    }

    public CheckoutSubmitVO submit(Long userId, String quoteId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.length() < 16 || idempotencyKey.length() > 128) {
            throw new CheckoutException("IDEMPOTENCY_KEY_REQUIRED", "请提供有效的 Idempotency-Key 提交令牌");
        }
        CheckoutQuoteEntity quote = checkoutMapper.getQuote(quoteId, userId);
        if (quote == null) throw new CheckoutException("QUOTE_NOT_FOUND", "报价不存在或不属于当前用户");
        if (!quote.getSubmitToken().equals(idempotencyKey)) {
            throw new CheckoutException("IDEMPOTENCY_CONFLICT", "提交令牌与 Idempotency-Key 不匹配");
        }

        String digest = sha256(quoteId);
        CheckoutSubmissionEntity claim = new CheckoutSubmissionEntity();
        claim.setUserId(userId);
        claim.setIdempotencyKey(idempotencyKey);
        claim.setRequestDigest(digest);
        claim.setQuoteId(quoteId);
        int inserted = checkoutMapper.insertSubmissionIgnore(claim);
        if (inserted == 0) {
            CheckoutSubmissionEntity existing = checkoutMapper.getSubmission(userId, idempotencyKey);
            if (existing == null || !digest.equals(existing.getRequestDigest())) {
                throw new CheckoutException("IDEMPOTENCY_CONFLICT", "Idempotency-Key 已用于不同的提交请求");
            }
            return replay(existing);
        }

        try {
            return commitService.commit(userId, quoteId, idempotencyKey);
        } catch (CheckoutException ex) {
            CheckoutException stored = refreshIfNeeded(userId, quote, ex);
            persistFailure(userId, idempotencyKey, stored);
            throw stored;
        } catch (Exception ex) {
            CheckoutException failure = new CheckoutException("CHECKOUT_INTERNAL_ERROR", "提交暂时失败，请查询提交结果后再操作");
            persistFailure(userId, idempotencyKey, failure);
            throw failure;
        }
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
        throw new CheckoutException("REQUEST_IN_PROGRESS", "订单提交处理中，请查询该提交令牌的状态");
    }

    private CheckoutException refreshIfNeeded(Long userId, CheckoutQuoteEntity quote, CheckoutException failure) {
        if (!"QUOTE_EXPIRED".equals(failure.getReason()) && !"PRICE_CHANGED".equals(failure.getReason())) return failure;
        CheckoutQuoteVO latest = null;
        try {
            CheckoutQuoteRequest request = quoteFactory.readRequest(quote.getRequestJson());
            latest = quoteFactory.create(userId, request);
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
