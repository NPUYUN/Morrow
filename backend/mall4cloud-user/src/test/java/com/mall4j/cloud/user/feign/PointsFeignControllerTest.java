package com.mall4j.cloud.user.feign;

import com.mall4j.cloud.api.user.dto.PointsGrantRequest;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.user.service.PointsLedgerService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class PointsFeignControllerTest {
    @Test void genericGrantCannotBypassTheOneRewardPerOrderItemGuard() {
        PointsLedgerService points = mock(PointsLedgerService.class);
        PointsFeignController controller = new PointsFeignController(points);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> controller.grant(
                new PointsGrantRequest(1L, "REVIEW_REWARD", "another-review-key", 5L, "review", null)));

        assertEquals("VALIDATION_FAILED", error.getCode());
        verifyNoInteractions(points);
    }
}
