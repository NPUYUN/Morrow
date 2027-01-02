package com.mall4j.cloud.order.controller.multishop;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderInternalNoteInput;
import com.mall4j.cloud.order.service.MerchantOrderInternalNoteService;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderInternalNoteVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/m/order")
public class MerchantOrderInternalNoteController {
    private static final String RESOURCE_PREFIX = "/mall4cloud_order/m/order/";
    private final BusinessAccess access;
    private final MerchantOrderInternalNoteService service;

    public MerchantOrderInternalNoteController(BusinessAccess access, MerchantOrderInternalNoteService service) {
        this.access = access;
        this.service = service;
    }

    @GetMapping("/{orderId}/internal-note")
    public ServerResponseEntity<MerchantOrderInternalNoteVO> read(@PathVariable String orderId) {
        var identity = access.require(1, RESOURCE_PREFIX + orderId + "/internal-note", 1);
        return ServerResponseEntity.success(service.read(identity, orderId));
    }

    @PutMapping("/{orderId}/internal-note")
    public ServerResponseEntity<MerchantOrderInternalNoteVO> save(@PathVariable String orderId,
                                                                  @Valid @org.springframework.web.bind.annotation.RequestBody MerchantOrderInternalNoteInput input) {
        // Read access remains required for this private order detail; write access is a separate grant.
        access.require(1, RESOURCE_PREFIX + orderId + "/internal-note", 1);
        var identity = access.require(1, RESOURCE_PREFIX + orderId + "/internal-note", 3);
        return ServerResponseEntity.success(service.save(identity, orderId, input));
    }
}
