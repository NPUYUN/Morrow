package com.mall4j.cloud.rbac.controller;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.util.BooleanUtil;
import com.mall4j.cloud.rbac.dto.MenuPermissionDTO;
import com.mall4j.cloud.rbac.model.MenuPermission;
import com.mall4j.cloud.rbac.service.MenuPermissionService;
import com.mall4j.cloud.rbac.vo.MenuPermissionVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import java.util.List;

/**
 * @author FrozenWatermelon
 * @date 2020/09/02
 */
@RequestMapping(value = "/menu_permission")
@RestController
@Tag(name = "权限接口")
public class MenuPermissionController {

	@Autowired
	private MenuPermissionService menuPermissionService;
	@Autowired private com.mall4j.cloud.rbac.service.ManagementPermissionService management;


	@GetMapping("/list_by_menu")
	@Operation(summary = "获取菜单资源列表" , description = "分页获取菜单资源列表")
	public ServerResponseEntity<List<MenuPermissionVO>> listByMenuId(Long menuId) {
		UserInfoInTokenBO identity = AuthUserContext.get();
		if (!isManagementIdentity(identity)) throw ApiV1Exception.rejected("FORBIDDEN");
		List<MenuPermissionVO> menuPermissionVOList = menuPermissionService.listByMenuId(menuId, identity.getSysType());
		return ServerResponseEntity.success(menuPermissionVOList);
	}

	@GetMapping
    public ServerResponseEntity<java.util.Map<String,Object>> getByMenuPermissionId(@RequestParam Long menuPermissionId) {
        if(!isPlatform(AuthUserContext.get()))throw ApiV1Exception.rejected("FORBIDDEN");
        return ServerResponseEntity.success(management.get(menuPermissionId));
    }
    @PostMapping
    public ServerResponseEntity<java.util.Map<String,Object>> save(@RequestBody com.fasterxml.jackson.databind.JsonNode body) {
        if(!isPlatform(AuthUserContext.get()))throw ApiV1Exception.rejected("FORBIDDEN");
        return ServerResponseEntity.success(management.get(management.save(body,false)));
    }
    @PutMapping
    public ServerResponseEntity<java.util.Map<String,Object>> update(@RequestBody com.fasterxml.jackson.databind.JsonNode body) {
        if(!isPlatform(AuthUserContext.get()))throw ApiV1Exception.rejected("FORBIDDEN");
        return ServerResponseEntity.success(management.get(management.save(body,true)));
    }
    @DeleteMapping
    public ServerResponseEntity<Void> delete(@RequestParam Long menuPermissionId,@RequestParam int version) {
        if(!isPlatform(AuthUserContext.get()))throw ApiV1Exception.rejected("FORBIDDEN");
        management.delete(menuPermissionId,version);return ServerResponseEntity.success();
    }

	@GetMapping(value = "/list")
	@Operation(summary = "获取当前用户拥有的权限" , description = "当前用户所拥有的所有权限，精确到按钮，实际上element admin里面的roles就可以理解成权限")
	public ServerResponseEntity<List<String>> permissions() {
		UserInfoInTokenBO userInfoInTokenBO = AuthUserContext.get();
		if (!isManagementIdentity(userInfoInTokenBO) || userInfoInTokenBO.getUserId() == null)
			throw ApiV1Exception.rejected("FORBIDDEN");
		return ServerResponseEntity.success(menuPermissionService.listUserPermissions(userInfoInTokenBO.getUserId(),
				userInfoInTokenBO.getSysType(), userInfoInTokenBO.getTenantId(),
				BooleanUtil.isTrue(userInfoInTokenBO.getIsAdmin())));
	}

	@GetMapping(value = "/page")
    public ServerResponseEntity<java.util.Map<String,Object>> pagePermissions(PageDTO pageDTO,@RequestParam(required=false) String keyword) {
        if(!isPlatform(AuthUserContext.get()))throw ApiV1Exception.rejected("FORBIDDEN");
        return ServerResponseEntity.success(management.page(pageDTO.getPageNum(),pageDTO.getPageSize(),null,keyword));
    }

	private boolean isManagementIdentity(UserInfoInTokenBO identity) {
		return identity != null && (Integer.valueOf(1).equals(identity.getSysType())
				|| Integer.valueOf(2).equals(identity.getSysType()));
	}

	private boolean isPlatform(UserInfoInTokenBO identity) {
		return identity != null && Integer.valueOf(2).equals(identity.getSysType())
				&& (identity.getTenantId() == null || Long.valueOf(0L).equals(identity.getTenantId()));
	}

}
