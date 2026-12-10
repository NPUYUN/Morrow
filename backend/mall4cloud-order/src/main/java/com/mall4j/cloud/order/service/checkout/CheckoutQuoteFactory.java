package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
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
        return persist(quoteId, userId, CheckoutPricingService.parseAddressId(request.getAddressId()), submitToken,
                price, request, Instant.now());
    }

    public CheckoutQuoteVO createBuyNow(Long userId, BuyNowQuoteRequest request) {
        String quoteId = UUID.randomUUID().toString();
        byte[] tokenBytes = new byte[32];
        SECURE_RANDOM.nextBytes(tokenBytes);
        String submitToken = HexFormat.of().formatHex(tokenBytes);
        CheckoutPricingResult price = pricingService.priceBuyNow(userId, request, quoteId, submitToken);
        return persist(quoteId, userId, CheckoutPricingService.parseAddressId(request.getAddressId()), submitToken,
                price, request, Instant.now());
    }

    private CheckoutQuoteVO persist(String quoteId, Long userId, Long addressId, String submitToken,
                                    CheckoutPricingResult price, Object request, Instant createdAt) {
        Instant expiresAt = createdAt.plus(5, ChronoUnit.MINUTES);
        CheckoutQuoteEntity quote = new CheckoutQuoteEntity();
        quote.setQuoteId(quoteId);
        quote.setUserId(userId);
        quote.setAddressId(addressId);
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
        return toView(price.snapshot(), createdAt, expiresAt);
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
        return toView(snapshot, Instant.now(), expiresAt);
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

    public BuyNowQuoteRequest readBuyNowRequest(String json) {
        try {
            return objectMapper.readValue(json, BuyNowQuoteRequest.class);
        } catch (Exception ex) {
            throw new CheckoutException("CHECKOUT_INTERNAL_ERROR", "直购报价数据异常，请重新报价");
        }
    }

    public CheckoutQuoteVO toView(CheckoutQuoteSnapshot snapshot, Instant createdAt, Instant expiresAt) {
        var shops = snapshot.shops().stream().map(shop -> new CheckoutQuoteVO.Shop(shop.shopId(), shop.shopName(),
                shop.items().stream().map(item -> new CheckoutQuoteVO.Item(item.skuId(), item.name(), item.skuName(),
                        item.count(), item.unitPriceFee(), item.itemTotalFee(), item.imageUrl(), item.availableStock(), item.priceSource())).toList(),
                shop.goodsFee(), shop.discountFee(), shop.pointsFee(), shop.freightFee(), shop.payableFee())).toList();
        java.util.List<Object> candidates=snapshot.availableCoupons().stream().map(raw->{
            if(!(raw instanceof java.util.Map<?,?> row)||row.get("couponInstanceId")==null)throw new CheckoutException("SERVICE_UNAVAILABLE","优惠券实例数据不完整");
            var item=new java.util.LinkedHashMap<String,Object>();item.put("couponId",row.get("couponInstanceId").toString());item.put("shopId",row.get("shopId")==null?null:row.get("shopId").toString());item.put("name",row.get("name"));item.put("discountFee",row.get("discountFee"));item.put("available",!Boolean.FALSE.equals(row.get("available")));item.put("unavailableReason",row.get("unavailableReason"));return (Object)item;
        }).toList();
        return new CheckoutQuoteVO(snapshot.quoteId(), createdAt, expiresAt, Instant.now(), shops,
                snapshot.goodsFee(), snapshot.discountFee(), snapshot.pointsFee(), snapshot.freightFee(),
                snapshot.payableFee(), candidates, snapshot.availablePoints(), snapshot.pointsFee(), java.util.List.of(),
                snapshot.sourcePaymentGroupId());
    }

    public CheckoutQuoteVO toView(CheckoutQuoteEntity entity) {
        CheckoutQuoteSnapshot snapshot = readSnapshot(entity.getSnapshotJson());
        Instant createdAt = entity.getCreateTime() == null ? Instant.now() : entity.getCreateTime().toInstant();
        Instant expiresAt = entity.getExpiresAtEpochMs() == null ? Instant.EPOCH : Instant.ofEpochMilli(entity.getExpiresAtEpochMs());
        return toView(snapshot, createdAt, expiresAt);
    }
}
