package com.mall4j.cloud.order.controller.multishop;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderInternalNoteInput;
import com.mall4j.cloud.order.service.MerchantOrderInternalNoteService;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderInternalNoteVO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class MerchantOrderInternalNoteControllerTest {
    private static final String URI = "/mall4cloud_order/m/order/9001/internal-note";

    @Test
    void requiresOrderReadAndSeparateWritePermissionBeforeSaving() {
        BusinessAccess access = mock(BusinessAccess.class);
        MerchantOrderInternalNoteService service = mock(MerchantOrderInternalNoteService.class);
        UserInfoInTokenBO identity = identity();
        when(access.require(1, URI, 1)).thenReturn(identity);
        when(access.require(1, URI, 3)).thenReturn(identity);
        when(service.save(any(), eq("9001"), any())).thenReturn(
                new MerchantOrderInternalNoteVO("9001", "内部记录", 1, "2026-12-31T14:00:00Z"));

        var input = new MerchantOrderInternalNoteInput();
        input.setVersion(0);
        input.setNote("内部记录");
        new MerchantOrderInternalNoteController(access, service).save("9001", input);

        verify(access).require(1, URI, 1);
        verify(access).require(1, URI, 3);
        verify(service).save(identity, "9001", input);
    }

    @Test
    void readsOnlyThroughTheOrderReadPermission() {
        BusinessAccess access = mock(BusinessAccess.class);
        MerchantOrderInternalNoteService service = mock(MerchantOrderInternalNoteService.class);
        UserInfoInTokenBO identity = identity();
        when(access.require(1, URI, 1)).thenReturn(identity);
        when(service.read(identity, "9001")).thenReturn(
                new MerchantOrderInternalNoteVO("9001", "只读视图", 1, null));

        var response = new MerchantOrderInternalNoteController(access, service).read("9001");

        assertEquals("只读视图", response.getData().note());
        verify(access).require(1, URI, 1);
        verify(access, never()).require(1, URI, 3);
    }

    private UserInfoInTokenBO identity() {
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(7001L);
        identity.setSysType(1);
        identity.setTenantId(7L);
        return identity;
    }
}
