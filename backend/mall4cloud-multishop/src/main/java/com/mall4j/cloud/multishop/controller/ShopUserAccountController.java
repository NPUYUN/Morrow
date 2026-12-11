package com.mall4j.cloud.multishop.controller;

import com.mall4j.cloud.api.auth.vo.AuthAccountVO;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.dto.ChangeAccountDTO;
import com.mall4j.cloud.multishop.service.ShopUserAccountService;
import com.mall4j.cloud.multishop.service.ShopUserService;
import com.mall4j.cloud.multishop.vo.ShopUserVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import java.util.Objects;

/**
 * @author FrozenWatermelon
 * @date 2020/09/02
 */
@RequestMapping(value = "/shop_user/account")
@RestController
@Tag(name = "店铺用户账号信息")
public class ShopUserAccountController {

	private final ShopUserAccountService shopUserAccountService;

	private final ShopUserService shopUserService;

	public ShopUserAccountController(ShopUserAccountService shopUserAccountService, ShopUserService shopUserService) {
		this.shopUserAccountService = shopUserAccountService;
		this.shopUserService = shopUserService;
	}


	@GetMapping
	@Operation(summary = "获取账号信息" , description = "获取账号信息")
	public ServerResponseEntity<?> getAccount(Long shopUserId) {
		if (shopUserService.getByUserId(shopUserId, AuthUserContext.get().getTenantId()) == null) {
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
		}
		var result = shopUserAccountService.getByUserIdAndSysType(shopUserId, AuthUserContext.get().getSysType());
        if (result == null || !result.isSuccess()) return result;
        var value=result.getData();
        return ServerResponseEntity.success(java.util.Map.of("shopUserId", value.getUserId().toString(), "userName", value.getUsername(), "status", value.getStatus(), "version", value.getVersion()));
	}


	@PostMapping
	@Operation(summary = "添加账号" , description = "添加账号")
	public ServerResponseEntity<?> addAccount(@Valid @RequestBody ChangeAccountDTO changeAccountDTO) {
		ShopUserVO shopUserVO = shopUserService.getByUserId(changeAccountDTO.getUserId(), AuthUserContext.get().getTenantId());
		if (shopUserVO == null) {
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND");
		}
		if (Objects.equals(shopUserVO.getHasAccount(), 1)) {
			return ServerResponseEntity.showFailMsg("已有账号，无需重复添加");
		}
		if (!Objects.equals(shopUserVO.getStatus(), 1)) {
			throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError("VALIDATION_FAILED", "status", "已停用员工不能创建账号");
		}
		var result = shopUserAccountService.save(changeAccountDTO);
        if (result == null || !result.isSuccess()) return result;
        return ServerResponseEntity.success(java.util.Map.of("shopUserId", changeAccountDTO.getUserId().toString(), "userName", changeAccountDTO.getUsername(), "status", changeAccountDTO.getStatus(), "version", changeAccountDTO.getVersion()+1));
	}

	@PutMapping
	@Operation(summary = "修改账号" , description = "修改账号")
	public ServerResponseEntity<?> updateAccount(@Valid @RequestBody ChangeAccountDTO changeAccountDTO) {
		ShopUserVO shopUserVO = shopUserService.getByUserId(changeAccountDTO.getUserId(), AuthUserContext.get().getTenantId());
		if (shopUserVO == null || Objects.equals(shopUserVO.getHasAccount(), 0)) {
			throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected(shopUserVO == null ? "NOT_FOUND" : "ACCOUNT_NOT_FOUND");
		}
		var result = shopUserAccountService.update(changeAccountDTO);
        if (result == null || !result.isSuccess()) return result;
        return ServerResponseEntity.success(java.util.Map.of("shopUserId", changeAccountDTO.getUserId().toString(), "userName", changeAccountDTO.getUsername(), "status", changeAccountDTO.getStatus(), "version", changeAccountDTO.getVersion()+1));
	}
}
