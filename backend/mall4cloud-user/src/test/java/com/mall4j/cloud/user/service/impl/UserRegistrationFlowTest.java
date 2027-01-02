package com.mall4j.cloud.user.service.impl;

import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.auth.dto.SmsCodeConsumeDTO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.auth.vo.AuthAccountVO;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.platform.feign.ConfigFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.util.ConsumerWebClient;
import com.mall4j.cloud.user.mapper.UserMapper;
import com.mall4j.cloud.user.model.User;
import com.mall4j.cloud.user.dto.UserRegisterDTO;
import com.mall4j.cloud.user.service.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserRegistrationFlowTest {
    private static final String PHONE = "19900000001";
    private static final long USER_ID = 82001L;
    private static final long AUTH_UID = 92001L;
    private static final String TERMS_VERSION = "2026-11";

    @Test
    void consumesRegisterCodeThenPersistsConsumerAccountUserAndConsent() {
        UserServiceImpl service = new UserServiceImpl();
        UserMapper users = mock(UserMapper.class);
        AccountFeignClient accounts = mock(AccountFeignClient.class);
        SegmentFeignClient ids = mock(SegmentFeignClient.class);
        ConfigFeignClient config = mock(ConfigFeignClient.class);
        MemberService members = mock(MemberService.class);
        ReflectionTestUtils.setField(service, "userMapper", users);
        ReflectionTestUtils.setField(service, "accountFeignClient", accounts);
        ReflectionTestUtils.setField(service, "segmentFeignClient", ids);
        ReflectionTestUtils.setField(service, "configFeignClient", config);
        ReflectionTestUtils.setField(service, "members", members);

        when(accounts.getByUsernameAndSysType(PHONE, SysTypeEnum.ORDINARY))
                .thenReturn(ServerResponseEntity.success((AuthAccountVO) null));
        when(config.getConfig("site.agreementVersion"))
                .thenReturn(ServerResponseEntity.success(TERMS_VERSION));
        when(ids.getSegmentId(User.DISTRIBUTED_ID_KEY)).thenReturn(ServerResponseEntity.success(USER_ID));
        when(accounts.consumeSmsCode(any(SmsCodeConsumeDTO.class))).thenReturn(ServerResponseEntity.success());
        when(accounts.save(any(AuthAccountDTO.class))).thenReturn(ServerResponseEntity.success(AUTH_UID));

        assertEquals(AUTH_UID, service.save(registration(), new ConsumerWebClient("MOBILE", "127.0.0.1", "IOS", "SAFARI/17")));

        var sms = org.mockito.ArgumentCaptor.forClass(SmsCodeConsumeDTO.class);
        verify(accounts).consumeSmsCode(sms.capture());
        assertEquals(PHONE, sms.getValue().getPhone());
        assertEquals("REGISTER", sms.getValue().getScene());
        assertEquals("sms_req_1", sms.getValue().getRequestId());
        assertEquals("123456", sms.getValue().getCode());

        var account = org.mockito.ArgumentCaptor.forClass(AuthAccountDTO.class);
        verify(accounts).save(account.capture());
        assertEquals(USER_ID, account.getValue().getUserId());
        assertEquals(0, account.getValue().getSysType());
        assertEquals(0, account.getValue().getIsAdmin());
        assertEquals(PHONE, account.getValue().getUsername());

        var user = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(users).save(user.capture());
        verify(users).insertRegistrationChannel(USER_ID, "MOBILE");
        assertEquals(USER_ID, user.getValue().getUserId());
        assertEquals("Morrow learner", user.getValue().getNickName());
        verify(users).insertRegistrationConsent(USER_ID, "TERMS", TERMS_VERSION, "127.0.0.1");
        verify(members).initialize(USER_ID);
        verify(accounts, never()).storeTokenAndGetVo(any());
    }

    @Test
    void refusesUnpublishedAgreementBeforeConsumingSmsOrWritingRows() {
        UserServiceImpl service = new UserServiceImpl();
        UserMapper users = mock(UserMapper.class);
        AccountFeignClient accounts = mock(AccountFeignClient.class);
        SegmentFeignClient ids = mock(SegmentFeignClient.class);
        ConfigFeignClient config = mock(ConfigFeignClient.class);
        ReflectionTestUtils.setField(service, "userMapper", users);
        ReflectionTestUtils.setField(service, "accountFeignClient", accounts);
        ReflectionTestUtils.setField(service, "segmentFeignClient", ids);
        ReflectionTestUtils.setField(service, "configFeignClient", config);

        when(accounts.getByUsernameAndSysType(PHONE, SysTypeEnum.ORDINARY))
                .thenReturn(ServerResponseEntity.success((AuthAccountVO) null));
        when(config.getConfig("site.agreementVersion"))
                .thenReturn(ServerResponseEntity.success("2026-12"));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.save(registration(), ConsumerWebClient.from(null)));
        assertEquals("VALIDATION_FAILED", error.getCode());
        verify(accounts, never()).consumeSmsCode(any());
        verify(accounts, never()).save(any());
        verifyNoInteractions(users, ids);
    }

    private static UserRegisterDTO registration() {
        UserRegisterDTO request = new UserRegisterDTO();
        request.setUserName(PHONE);
        request.setPassword("Morrow#123");
        request.setSmsRequestId("sms_req_1");
        request.setSmsCode("123456");
        request.setAgreementVersion(TERMS_VERSION);
        request.setNickName("Morrow learner");
        return request;
    }
}
