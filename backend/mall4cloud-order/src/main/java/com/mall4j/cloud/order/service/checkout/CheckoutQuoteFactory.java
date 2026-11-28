package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteVO;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class CheckoutQuoteFactory {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    @Autowired private CheckoutMapper checkoutMapper;
    @Autowired private CheckoutPricingService pricingService;
    @Autowired private ObjectMapper objectMapper;

    public CheckoutQuoteVO create(Long userId, CheckoutQuoteRequest request) {
        String quoteId = UUID.randomUUID().toString();
        byte[] tokenBytes = new byte[32];
        SECURE_RANDOM.nextBytes(tokenBytes);
        String submitToken = HexFormat.of().formatHex(tokenBytes);
        CheckoutPricingResult price = pricingService.price(userId, request, quoteId, submitToken);
        Instant expiresAt = Instant.now().plus(5, ChronoUnit.MINUTES);
        CheckoutQuoteEntity quote = new CheckoutQuoteEntity();
        quote.setQuoteId(quoteId);
        quote.setUserId(userId);
        quote.setAddressId(CheckoutPricingService.parseAddressId(request.getAddressId()));
        quote.setSubmitToken(submitToken);
        quote.setStatus("CREATED");
        quote.setExpiresAtEpochMs(expiresAt.toEpochMilli());
        try {
            quote.setRequestJson(objectMapper.writeValueAsString(request));
            quote.setSnapshotJson(objectMapper.writeValueAsString(price.snapshot()));
            quote.setAddressSnapshotJson(objectMapper.writeValueAsString(price.merger().getUserAddr()));
        } catch (Exception ex) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "报价暂时无法保存，请稍后重试");
        }
        checkoutMapper.insertQuote(quote);
        return toView(price.snapshot(), expiresAt);
    }

    public CheckoutQuoteVO createReplacement(Long userId, CheckoutQuoteRequest request,
                                             CheckoutQuoteSnapshot data, Instant expiresAt, UserAddrVO address) {
        String quoteId = UUID.randomUUID().toString();
        byte[] tokenBytes = new byte[32];
        SECURE_RANDOM.nextBytes(tokenBytes);
        String submitToken = HexFormat.of().formatHex(tokenBytes);
        CheckoutQuoteSnapshot snapshot = new CheckoutQuoteSnapshot(quoteId, submitToken, request.getAddressId(),
                data.cartItemIds(), data.shops(), data.goodsFee(), data.discountFee(), data.pointsFee(),
                data.freightFee(), data.payableFee(), data.availableCoupons(), data.availablePoints(),
                data.remarksByShop(), data.invoice(), "REPLACEMENT", data.sourcePaymentGroupId(),
                data.sourceOrderIds(), data.replacementPaymentDeadlineEpochMs());
        CheckoutQuoteEntity quote = new CheckoutQuoteEntity();
        quote.setQuoteId(quoteId);
        quote.setUserId(userId);
        quote.setAddressId(CheckoutPricingService.parseAddressId(request.getAddressId()));
        quote.setSubmitToken(submitToken);
        quote.setStatus("CREATED");
        quote.setExpiresAtEpochMs(expiresAt.toEpochMilli());
        try {
            quote.setRequestJson(objectMapper.writeValueAsString(request));
            quote.setSnapshotJson(objectMapper.writeValueAsString(snapshot));
            quote.setAddressSnapshotJson(objectMapper.writeValueAsString(address));
        } catch (Exception ex) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "替换报价暂时无法保存，请稍后重试");
        }
        checkoutMapper.insertQuote(quote);
        return toView(snapshot, expiresAt);
    }

    public CheckoutQuoteSnapshot readSnapshot(String json) {
        try {
            return objectMapper.readValue(json, CheckoutQuoteSnapshot.class);
        } catch (Exception ex) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "报价数据异常，请重新报价");
        }
    }

    public CheckoutQuoteRequest readRequest(String json) {
        try {
            return objectMapper.readValue(json, CheckoutQuoteRequest.class);
        } catch (Exception ex) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "报价数据异常，请重新报价");
        }
    }

    public CheckoutQuoteVO toView(CheckoutQuoteSnapshot snapshot, Instant expiresAt) {
        return new CheckoutQuoteVO(snapshot.quoteId(), snapshot.submitToken(), expiresAt, snapshot.shops(),
                snapshot.goodsFee(), snapshot.discountFee(), snapshot.pointsFee(), snapshot.freightFee(),
                snapshot.payableFee(), snapshot.availableCoupons(), snapshot.availablePoints(),
                snapshot.remarksByShop(), snapshot.invoice());
    }
}
