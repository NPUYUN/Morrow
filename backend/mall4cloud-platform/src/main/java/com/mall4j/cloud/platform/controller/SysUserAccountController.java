package com.mall4j.cloud.platform.controller;

import com.mall4j.cloud.api.auth.vo.AuthAccountVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.platform.dto.ChangeAccountDTO;
import com.mall4j.cloud.platform.service.SysUserAccountService;
import com.mall4j.cloud.platform.service.SysUserService;
import com.mall4j.cloud.platform.vo.SysUserVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.Objects;

/**
 * @author lhd
 * @date 2020/12/21
 */
@RequestMapping(value = "/sys_user/account")
@RestController
@Tag(name = "平台用户账号信息")
public class SysUserAccountController {

	private final SysUserAccountService SysUserAccountService;

	private final SysUserService SysUserService;

	public SysUserAccountController(SysUserAccountService sysUserAccountService, SysUserService sysUserService) {
		this.SysUserAccountService = sysUserAccountService;
		this.SysUserService = sysUserService;
	}


	@GetMapping
	@Operation(summary = "获取账号信息" , description = "获取账号信息")
	public ServerResponseEntity<?> getAccount(@RequestParam("sysUserId") Long userId) {
		var result = SysUserAccountService.getByUserIdAndSysType(userId, AuthUserContext.get().getSysType());
        if (result == null || !result.isSuccess()) return result;
        var value=result.getData();
        return ServerResponseEntity.success(java.util.Map.of("sysUserId", value.getUserId().toString(), "userName", value.getUsername(), "status", value.getStatus(), "version", value.getVersion()));
	}


	@PostMapping
	@Operation(summary = "添加账号" , description = "添加账号")
	public ServerResponseEntity<?> addAccount(@Valid @RequestBody ChangeAccountDTO changeAccountDTO) {
		SysUserVO sysUserVO = SysUserService.getByUserId(changeAccountDTO.getUserId());
		if (sysUserVO == null) {
			return ServerResponseEntity.showFailMsg("无法获取账户信息");
		}
		if (Objects.equals(sysUserVO.getHasAccount(), 1)) {
			return ServerResponseEntity.showFailMsg("已有账号，无需重复添加");
		}
		if (!Objects.equals(sysUserVO.getStatus(), 1)) {
			throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError("VALIDATION_FAILED", "status", "已停用员工不能创建账号");
		}
		var result = SysUserAccountService.save(changeAccountDTO);
        if (result == null || !result.isSuccess()) return result;
        return ServerResponseEntity.success(java.util.Map.of("sysUserId", changeAccountDTO.getUserId().toString(), "userName", changeAccountDTO.getUsername(), "status", changeAccountDTO.getStatus(), "version", changeAccountDTO.getVersion()+1));
	}

	@PutMapping
	@Operation(summary = "修改账号" , description = "修改账号")
	public ServerResponseEntity<?> updateAccount(@Valid @RequestBody ChangeAccountDTO changeAccountDTO) {
		SysUserVO sysUserVO = SysUserService.getByUserId(changeAccountDTO.getUserId());
		if (sysUserVO == null || Objects.equals(sysUserVO.getHasAccount(), 0)) {
			return ServerResponseEntity.showFailMsg("无法获取账户信息");
		}
		var result = SysUserAccountService.update(changeAccountDTO);
        if (result == null || !result.isSuccess()) return result;
        return ServerResponseEntity.success(java.util.Map.of("sysUserId", changeAccountDTO.getUserId().toString(), "userName", changeAccountDTO.getUsername(), "status", changeAccountDTO.getStatus(), "version", changeAccountDTO.getVersion()+1));
	}
}
