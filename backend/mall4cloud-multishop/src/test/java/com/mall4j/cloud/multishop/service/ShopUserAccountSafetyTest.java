package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.dto.ChangeAccountDTO;
import com.mall4j.cloud.multishop.mapper.ShopUserMapper;
import com.mall4j.cloud.multishop.service.impl.ShopUserAccountServiceImpl;
import com.mall4j.cloud.multishop.vo.ShopUserVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ShopUserAccountSafetyTest {
    @AfterEach void cleanup() { AuthUserContext.clean(); }

    @Test void disabledEmployeeCannotBeReenabledThroughTheAccountEditor() {
        ShopUserMapper mapper = mock(ShopUserMapper.class);
        AccountFeignClient accounts = mock(AccountFeignClient.class);
        ShopUserAccountServiceImpl service = service(mapper, accounts);
        ShopUserVO employee = new ShopUserVO(); employee.setShopUserId(88L); employee.setShopId(77L); employee.setVersion(1); employee.setStatus(0);
        when(mapper.lockByUserId(88L, 77L)).thenReturn(employee);
        ChangeAccountDTO request = new ChangeAccountDTO(); request.setVersion(1); request.setUserId(88L); request.setStatus(1);
        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.update(request));
        assertEquals("VALIDATION_FAILED", error.getCode());
        assertEquals("status", error.getFieldErrors().get(0).field());
        verifyNoInteractions(accounts); verify(mapper, never()).update(any());
    }

    @Test void disablingAnAccountAlsoDisablesItsEmployeeInTheTransaction() {
        ShopUserMapper mapper = mock(ShopUserMapper.class);
        AccountFeignClient accounts = mock(AccountFeignClient.class);
        ShopUserAccountServiceImpl service = service(mapper, accounts);
        ShopUserVO employee = new ShopUserVO(); employee.setShopUserId(88L); employee.setShopId(77L); employee.setVersion(1); employee.setStatus(1);
        when(mapper.lockByUserId(88L, 77L)).thenReturn(employee);
        when(accounts.update(any())).thenReturn(ServerResponseEntity.success());
        ChangeAccountDTO request = new ChangeAccountDTO(); request.setVersion(1); request.setUserId(88L); request.setStatus(0);
        assertTrue(service.update(request).isSuccess());
        verify(mapper).update(argThat(row -> row.getShopUserId().equals(88L) && row.getShopId().equals(77L) && row.getStatus() == 0));
    }

    private ShopUserAccountServiceImpl service(ShopUserMapper mapper, AccountFeignClient accounts) {
        UserInfoInTokenBO identity = new UserInfoInTokenBO(); identity.setUserId(1L); identity.setSysType(1); identity.setTenantId(77L); AuthUserContext.set(identity);
        ShopUserAccountServiceImpl service = new ShopUserAccountServiceImpl();
        ReflectionTestUtils.setField(service, "shopUserMapper", mapper); ReflectionTestUtils.setField(service, "accountFeignClient", accounts);
        return service;
    }
}
