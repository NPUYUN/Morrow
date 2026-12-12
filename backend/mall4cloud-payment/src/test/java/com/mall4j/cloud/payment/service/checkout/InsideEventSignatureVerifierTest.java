package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InsideEventSignatureVerifierTest {
    @Mock private CheckoutPaymentAttemptMapper mapper;
    @InjectMocks private InsideEventSignatureVerifier verifier;

    @Test
    void verifiesCanonicalHmacAndPersistsNonceOnce() throws Exception {
        ReflectionTestUtils.setField(verifier, "secret", "local-test-secret");
        byte[] body = "{\"eventId\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8);
        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        String nonce = "nonce_1234567890";
        String signature = signature("local-test-secret", "POST", "/mall4cloud_payment/inside/events/payment", timestamp, nonce, body);
        when(mapper.insertNonceIgnore(eq(nonce), anyLong())).thenReturn(1, 0);

        assertDoesNotThrow(() -> verifier.verify("POST", "/mall4cloud_payment/inside/events/payment", timestamp, nonce, signature, body));
        CheckoutPaymentException replay = assertThrows(CheckoutPaymentException.class,
                () -> verifier.verify("POST", "/mall4cloud_payment/inside/events/payment", timestamp, nonce, signature, body));
        assertEquals("SIGNATURE_INVALID", replay.getReason());
        verify(mapper, times(2)).purgeExpiredNonces(anyLong());
    }

    @Test
    void rejectsWrongSignatureBeforeNonceInsert() {
        ReflectionTestUtils.setField(verifier, "secret", "local-test-secret");
        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class,
                () -> verifier.verify("POST", "/mall4cloud_payment/inside/events/payment",
                        String.valueOf(Instant.now().getEpochSecond()), "nonce_1", "0".repeat(64), new byte[0]));
        assertEquals("SIGNATURE_INVALID", error.getReason());
        verify(mapper, never()).insertNonceIgnore(anyString(), anyLong());
    }

    private String signature(String secret, String method, String path, String timestamp, String nonce, byte[] body) throws Exception {
        String bodyHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        String canonical = method + "\n" + path + "\n" + timestamp + "\n" + nonce + "\n" + bodyHash;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
    }
}
