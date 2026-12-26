package com.mall4j.cloud.order.controller.multishop;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.dto.merchant.MerchantMessageReadInput;
import com.mall4j.cloud.order.service.MerchantMessageService;
import com.mall4j.cloud.order.vo.merchant.MerchantMessagePageVO;
import com.mall4j.cloud.order.vo.merchant.MerchantMessageUnreadVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/m/messages")
public class MerchantMessageController {
    private final MerchantMessageService service;

    public MerchantMessageController(MerchantMessageService service) { this.service = service; }

    @GetMapping("/page")
    public ServerResponseEntity<MerchantMessagePageVO> page(
            @RequestParam(value = "scope", required = false) String scope,
            @RequestParam(value = "pageNum", required = false) Integer pageNum,
            @RequestParam(value = "pageSize", required = false) Integer pageSize,
            @RequestParam(value = "unreadOnly", required = false) Boolean unreadOnly) {
        return ServerResponseEntity.success(service.page(AuthUserContext.get(), scope, pageNum, pageSize, unreadOnly));
    }

    @GetMapping("/unread-count")
    public ServerResponseEntity<MerchantMessageUnreadVO> unreadCount() {
        return ServerResponseEntity.success(service.unreadCount(AuthUserContext.get()));
    }

    @PutMapping("/read")
    public ServerResponseEntity<Integer> read(@RequestBody MerchantMessageReadInput input) {
        return ServerResponseEntity.success(service.markRead(AuthUserContext.get(), input));
    }
}
