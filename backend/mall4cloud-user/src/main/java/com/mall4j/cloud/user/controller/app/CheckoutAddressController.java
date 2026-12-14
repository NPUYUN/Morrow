package com.mall4j.cloud.user.controller.app;

import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.user.service.UserAddrService;
import com.mall4j.cloud.user.vo.CheckoutAddressVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

/** Checkout naming compatibility; the legacy /user_addr routes remain unchanged. */
@RestController
@RequestMapping("/a/address")
@Tag(name = "app-结算地址")
public class CheckoutAddressController {

    @Autowired
    private UserAddrService userAddrService;

    @GetMapping("/list")
    @Operation(summary = "获取当前消费者的结算地址")
    public ServerResponseEntity<List<CheckoutAddressVO>> list() {
        Long userId = AuthUserContext.get().getUserId();
        List<CheckoutAddressVO> addresses = userAddrService.list(userId).stream()
                .map(this::toCheckoutAddress)
                .collect(Collectors.toList());
        return ServerResponseEntity.success(addresses);
    }

    private CheckoutAddressVO toCheckoutAddress(UserAddrVO source) {
        CheckoutAddressVO result = new CheckoutAddressVO();
        result.setAddressId(source.getAddrId() == null ? null : source.getAddrId().toString());
        result.setRecipient(source.getConsignee());
        result.setPhone(source.getMobile());
        result.setProvince(source.getProvince());
        result.setCity(source.getCity());
        result.setDistrict(source.getArea());
        result.setDetail(source.getAddr());
        result.setIsDefault(source.getIsDefault());
        return result;
    }
}
