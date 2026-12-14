package com.mall4j.cloud.rbac.controller;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.rbac.service.PermissionSessionService;
import com.mall4j.cloud.rbac.vo.PermissionSessionVO;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/session")
public class PermissionSessionController {
    private final PermissionSessionService sessionService;

    public PermissionSessionController(PermissionSessionService sessionService) {
        this.sessionService = sessionService;
    }

    @GetMapping
    @Operation(summary = "读取当前账号可信权限会话")
    public ServerResponseEntity<PermissionSessionVO> current() {
        return ServerResponseEntity.success(sessionService.current(AuthUserContext.get()));
    }
}
