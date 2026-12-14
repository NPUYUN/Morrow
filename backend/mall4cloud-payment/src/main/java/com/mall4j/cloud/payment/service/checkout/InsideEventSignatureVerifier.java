package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

/** Authenticates service-to-service normalized events independently of gateway headers. */
@Component
public class InsideEventSignatureVerifier {
    private static final long TOLERANCE_SECONDS = 300;
    @Value("${morrow.inside.events.secret:}") private String secret;
    @Autowired private CheckoutPaymentAttemptMapper mapper;

    public void verify(String method, String path, String timestamp, String nonce, String signature, byte[] body) {
        if (secret == null || secret.isBlank() || timestamp == null || nonce == null || signature == null
                || !timestamp.matches("[0-9]{10}") || !nonce.matches("[A-Za-z0-9_-]{1,128}")
                || !signature.matches("[a-f0-9]{64}")) {
            throw invalid();
        }
        long issuedAt;
        try { issuedAt = Long.parseLong(timestamp); }
        catch (NumberFormatException ex) { throw invalid(); }
        if (Math.abs(Instant.now().getEpochSecond() - issuedAt) > TOLERANCE_SECONDS) throw invalid();
        String canonical = method.toUpperCase() + "\n" + path + "\n" + timestamp + "\n" + nonce + "\n" + sha256(body);
        byte[] expected = hmac(canonical);
        byte[] supplied;
        try { supplied = HexFormat.of().parseHex(signature); }
        catch (IllegalArgumentException ex) { throw invalid(); }
        if (!MessageDigest.isEqual(expected, supplied)) throw invalid();

        long now = Instant.now().toEpochMilli();
        mapper.purgeExpiredNonces(now);
        if (mapper.insertNonceIgnore(nonce, now + TOLERANCE_SECONDS * 1000) != 1) {
            throw new CheckoutPaymentException("SIGNATURE_INVALID", "内部事件 nonce 已使用");
        }
    }

    private byte[] hmac(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new CheckoutPaymentException("SIGNATURE_INVALID", "内部事件签名配置不可用");
        }
    }

    private String sha256(byte[] body) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    private CheckoutPaymentException invalid() {
        return new CheckoutPaymentException("SIGNATURE_INVALID", "内部事件签名缺失、无效或已过期");
    }
}
