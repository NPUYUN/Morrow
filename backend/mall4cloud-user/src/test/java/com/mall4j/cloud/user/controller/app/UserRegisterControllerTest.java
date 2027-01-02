package com.mall4j.cloud.user.controller.app;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.user.dto.UserRegisterDTO;
import com.mall4j.cloud.user.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserRegisterControllerTest {
    @Test
    void registrationReturnsNullDataAndDoesNotIssueASession() {
        UserRegisterController controller = new UserRegisterController();
        UserService users = mock(UserService.class);
        ReflectionTestUtils.setField(controller, "userService", users);

        var http = new MockHttpServletRequest();
        http.addHeader("Sec-CH-UA-Mobile", "?1");
        http.addHeader("X-Forwarded-For", "203.0.113.101");
        var response = controller.register(valid(), http);

        assertTrue(response.isSuccess());
        assertNull(response.getData());
        verify(users).save(any(UserRegisterDTO.class),
                argThat(client -> "MOBILE".equals(client.channel()) && "127.0.0.1".equals(client.peerIp())));
    }

    @Test
    void rejectsClientIdentityAndUnknownFieldsBeforeCallingService() {
        UserRegisterController controller = new UserRegisterController();
        UserService users = mock(UserService.class);
        ReflectionTestUtils.setField(controller, "userService", users);
        UserRegisterDTO request = valid();
        request.addUnknownField("sysType", null);

        assertEquals("VALIDATION_FAILED", assertThrows(ApiV1Exception.class,
                () -> controller.register(request, new MockHttpServletRequest())).getCode());
        verifyNoInteractions(users);
    }

    @Test
    void consumerPasswordPolicyRejectsWeakOrPhoneEqualPasswords() {
        UserRegisterController controller = new UserRegisterController();
        ReflectionTestUtils.setField(controller, "userService", mock(UserService.class));
        UserRegisterDTO request = valid();
        request.setPassword("lettersonly");
        assertEquals("VALIDATION_FAILED", assertThrows(ApiV1Exception.class,
                () -> controller.register(request, new MockHttpServletRequest())).getCode());
        request.setPassword("19900000001");
        assertEquals("VALIDATION_FAILED", assertThrows(ApiV1Exception.class,
                () -> controller.register(request, new MockHttpServletRequest())).getCode());
    }

    @Test
    void rejectsJsonNumbersWhereContractRequiresStringsWithAFieldValidationError() throws Exception {
        UserRegisterController controller = new UserRegisterController();
        ReflectionTestUtils.setField(controller, "userService", mock(UserService.class));
        UserRegisterDTO request = new ObjectMapper().readValue("""
                {"userName":19900000001,"password":"Morrow#123","smsRequestId":"sms_req_1",
                 "smsCode":"123456","agreementVersion":"2026-11"}
                """, UserRegisterDTO.class);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> controller.register(request, new MockHttpServletRequest()));
        assertEquals("VALIDATION_FAILED", error.getCode());
        assertEquals("userName", error.getFieldErrors().get(0).field());
    }

    private static UserRegisterDTO valid() {
        UserRegisterDTO request = new UserRegisterDTO();
        request.setUserName("19900000001");
        request.setPassword("Morrow#123");
        request.setSmsRequestId("sms_req_1");
        request.setSmsCode("123456");
        request.setAgreementVersion("2026-11");
        return request;
    }
}
