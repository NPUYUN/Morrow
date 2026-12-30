package com.mall4j.cloud.order.service;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.order.dto.app.CancelOrderRequest;
import com.mall4j.cloud.order.vo.app.CancelOrderResultVO;
import io.seata.core.context.RootContext;
import io.seata.rm.datasource.exec.LockConflictException;
import io.seata.rm.datasource.exec.LockWaitTimeoutException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.HexFormat;

import static com.mall4j.cloud.common.util.BusinessInput.field;
import static com.mall4j.cloud.common.util.BusinessInput.key;

/** Keep retries outside both Spring and Seata transaction boundaries. */
@Service
public class PaidOrderCancellationService {
    private final PaidOrderCancellationTransaction transaction;

    public PaidOrderCancellationService(PaidOrderCancellationTransaction transaction) {
        this.transaction = transaction;
    }

    record Intent(long orderId, int version, String reason, String key) {
        String path() { return "/mall4cloud_order/a/orders/" + orderId + "/cancel-paid"; }
        String digest() { return hash("POST\n" + path() + "\n" + version + "\n" + reason); }
    }

    public CancelOrderResultVO cancel(long orderId, CancelOrderRequest input, String key) {
        BusinessAccess.consumer();
        key(key);
        if (input == null || input.getVersion() == null || input.getVersion() < 1 || input.getReason() == null
                || input.getReason().isBlank() || input.getReason().length() > 200
                || input.getReason().chars().anyMatch(Character::isISOControl)
                || !input.getUnknownFields().isEmpty()) throw field("body", "请提供有效版本和1至200字符取消原因");
        var intent = new Intent(orderId, input.getVersion(), input.getReason(), key);
        try {
            var created = transaction.create(intent);
            if (created.isPresent()) return created.get();
        } catch (RuntimeException failure) {
            // Only reconcile a contended claim after the failed transaction has exited.
            // Never rerun the refund authorization, swallow business errors or infer success.
            if (!lockConflict(failure) || RootContext.inGlobalTransaction()
                    || TransactionSynchronizationManager.isActualTransactionActive()) throw failure;
            return transaction.replay(intent).orElseThrow(() -> failure);
        }
        return transaction.replay(intent).orElseThrow(() -> ApiV1Exception.rejected("SERVICE_UNAVAILABLE"));
    }

    private static boolean lockConflict(Throwable failure) {
        boolean conflict = false;
        for (int i = 0; failure != null && i < 16; i++, failure = failure.getCause()) {
            if (failure instanceof ApiV1Exception) return false;
            conflict |= failure instanceof PessimisticLockingFailureException
                    || failure instanceof LockConflictException || failure instanceof LockWaitTimeoutException
                    || (failure instanceof SQLException sql && (sql.getErrorCode() == 1213
                    || sql.getErrorCode() == 1205 || "40001".equals(sql.getSQLState())));
        }
        return conflict;
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
