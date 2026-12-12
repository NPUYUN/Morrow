package com.mall4j.cloud.auth.controller;

import com.mall4j.cloud.auth.dto.PasswordResetRequest;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.auth.model.AuthAccount;
import com.mall4j.cloud.auth.service.AuthAccountService;
import com.mall4j.cloud.auth.service.SmsCodeService;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class ConsumerPasswordResetTest {
    private static final String PHONE = "19900000001";
    private static final long UID = 71001L;
    private static final long USER_ID = 81001L;

    @Test
    void resetsOnlyTheConsumerAccountAndRevokesAllItsSessions() {
        PasswordController controller = new PasswordController();
        TokenStore tokenStore = mock(TokenStore.class);
        AuthAccountService accounts = mock(AuthAccountService.class);
        SmsCodeService smsCodes = mock(SmsCodeService.class);
        ReflectionTestUtils.setField(controller, "tokenStore", tokenStore);
        ReflectionTestUtils.setField(controller, "authAccountService", accounts);
        ReflectionTestUtils.setField(controller, "smsCodeService", smsCodes);
        when(accounts.getAccountByInputUserName(PHONE, 0)).thenReturn(account());
        when(accounts.updatePassword(USER_ID, 0, "Morrow#456")).thenReturn(1);

        var response = controller.resetConsumerPassword(request());

        assertTrue(response.isSuccess());
        assertNull(response.getData());
        verify(accounts).getAccountByInputUserName(PHONE, 0);
        verify(smsCodes).consume(argThat(code -> "RESET_PASSWORD".equals(code.getScene())
                && PHONE.equals(code.getPhone()) && "sms_req_1".equals(code.getRequestId())));
        verify(accounts).updatePassword(USER_ID, 0, "Morrow#456");
        verify(accounts).clearLoginProtection(PHONE, 0);
        verify(tokenStore).deleteAllToken("0", UID);
        verifyNoMoreInteractions(tokenStore);
    }

    @Test
    void doesNotChangePasswordWhenSmsProofIsRejected() {
        PasswordController controller = new PasswordController();
        AuthAccountService accounts = mock(AuthAccountService.class);
        SmsCodeService smsCodes = mock(SmsCodeService.class);
        ReflectionTestUtils.setField(controller, "authAccountService", accounts);
        ReflectionTestUtils.setField(controller, "smsCodeService", smsCodes);
        when(accounts.getAccountByInputUserName(PHONE, 0)).thenReturn(account());
        doThrow(ApiV1Exception.rejected("SMS_CODE_INVALID")).when(smsCodes).consume(any());

        assertEquals("SMS_CODE_INVALID", assertThrows(ApiV1Exception.class,
                () -> controller.resetConsumerPassword(request())).getCode());
        verify(accounts, never()).updatePassword(any(), any(), any());
    }

    private static AuthAccount account() {
        AuthAccount account = new AuthAccount();
        account.setUid(UID);
        account.setUserId(USER_ID);
        account.setSysType(0);
        account.setStatus(1);
        account.setUsername(PHONE);
        return account;
    }

    private static PasswordResetRequest request() {
        PasswordResetRequest request = new PasswordResetRequest();
        request.setPhone(PHONE);
        request.setSmsRequestId("sms_req_1");
        request.setCode("123456");
        request.setNewPassword("Morrow#456");
        return request;
    }
}
