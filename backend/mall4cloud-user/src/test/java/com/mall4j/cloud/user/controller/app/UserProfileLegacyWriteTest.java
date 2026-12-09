package com.mall4j.cloud.user.controller.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.user.service.ConsumerSettingsService;
import com.mall4j.cloud.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserProfileLegacyWriteTest {
    @Test void legacyPicUrlCannotBypassReadyClaimOrVersionValidation() throws Exception {
        var settings = mock(ConsumerSettingsService.class); var users = mock(UserService.class);
        var controller = new UserController(); ReflectionTestUtils.setField(controller,"consumerSettings",settings);
        ReflectionTestUtils.setField(controller,"userService",users);
        var input = new ObjectMapper().readTree("{\"pic\":\"https://unclaimed.example/avatar.png\",\"nickName\":\"bypass\"}");
        assertEquals("VALIDATION_FAILED",assertThrows(ApiV1Exception.class,() -> controller.updateUser(input)).getCode());
        verifyNoInteractions(settings,users);
    }
}
