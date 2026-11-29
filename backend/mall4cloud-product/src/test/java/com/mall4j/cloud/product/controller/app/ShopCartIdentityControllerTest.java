package com.mall4j.cloud.product.controller.app;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.shopcart.CheckShopCartItemDTO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ShopCartService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class ShopCartIdentityControllerTest {

    private static final long USER_ID = 101L;
    private static final long ITEM_ID = 300L;

    @AfterEach
    void cleanContext() {
        AuthUserContext.clean();
    }

    @Test
    void deleteAndCheckUseTheAuthenticatedUserId() throws Exception {
        ShopCartController controller = new ShopCartController();
        ShopCartService service = mock(ShopCartService.class);
        setField(controller, "shopCartService", service);
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(USER_ID);
        AuthUserContext.set(identity);
        when(service.deleteShopCartItemsByShopCartItemIds(USER_ID, Collections.singletonList(ITEM_ID)))
                .thenReturn(ServerResponseEntity.success());
        CheckShopCartItemDTO check = new CheckShopCartItemDTO();
        check.setShopCartItemId(ITEM_ID);
        check.setIsChecked(1);
        when(service.checkShopCartItems(USER_ID, Collections.singletonList(check)))
                .thenReturn(ServerResponseEntity.success());

        assertTrue(controller.deleteItem(Collections.singletonList(ITEM_ID)).isSuccess());
        assertTrue(controller.checkItems(Collections.singletonList(check)).isSuccess());

        verify(service).deleteShopCartItemsByShopCartItemIds(USER_ID, Collections.singletonList(ITEM_ID));
        verify(service).checkShopCartItems(USER_ID, Collections.singletonList(check));
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
