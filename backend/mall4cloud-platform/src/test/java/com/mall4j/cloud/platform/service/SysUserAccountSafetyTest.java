package com.mall4j.cloud.platform.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.platform.dto.ChangeAccountDTO;
import com.mall4j.cloud.platform.mapper.SysUserMapper;
import com.mall4j.cloud.platform.service.impl.SysUserAccountServiceImpl;
import com.mall4j.cloud.platform.vo.SysUserVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SysUserAccountSafetyTest {
    @AfterEach void cleanup() { AuthUserContext.clean(); }

    @Test void disabledEmployeeCannotBeReenabledThroughTheAccountEditor() {
        SysUserMapper mapper = mock(SysUserMapper.class);
        AccountFeignClient accounts = mock(AccountFeignClient.class);
        SysUserAccountServiceImpl service = service(mapper, accounts);
        SysUserVO employee = new SysUserVO(); employee.setSysUserId(88L); employee.setVersion(1); employee.setStatus(0);
        when(mapper.lockByUserId(88L)).thenReturn(employee);
        ChangeAccountDTO request = new ChangeAccountDTO(); request.setVersion(1); request.setUserId(88L); request.setStatus(1);
        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.update(request));
        assertEquals("VALIDATION_FAILED", error.getCode());
        verifyNoInteractions(accounts); verify(mapper, never()).update(any());
    }

    @Test void disablingAnAccountAlsoDisablesItsEmployeeInTheTransaction() {
        SysUserMapper mapper = mock(SysUserMapper.class);
        AccountFeignClient accounts = mock(AccountFeignClient.class);
        SysUserAccountServiceImpl service = service(mapper, accounts);
        SysUserVO employee = new SysUserVO(); employee.setSysUserId(88L); employee.setVersion(1); employee.setStatus(1);
        when(mapper.lockByUserId(88L)).thenReturn(employee);
        when(accounts.update(any())).thenReturn(ServerResponseEntity.success());
        ChangeAccountDTO request = new ChangeAccountDTO(); request.setVersion(1); request.setUserId(88L); request.setStatus(0);
        assertTrue(service.update(request).isSuccess());
        verify(mapper).update(argThat(row -> row.getSysUserId().equals(88L) && row.getStatus() == 0));
    }

    private SysUserAccountServiceImpl service(SysUserMapper mapper, AccountFeignClient accounts) {
        UserInfoInTokenBO identity = new UserInfoInTokenBO(); identity.setUserId(1L); identity.setSysType(2); AuthUserContext.set(identity);
        SysUserAccountServiceImpl service = new SysUserAccountServiceImpl();
        ReflectionTestUtils.setField(service, "sysUserMapper", mapper); ReflectionTestUtils.setField(service, "accountFeignClient", accounts);
        return service;
    }
}
