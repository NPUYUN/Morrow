package com.mall4j.cloud.platform.service.impl;

import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.auth.vo.AuthAccountVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.util.IpHelper;
import com.mall4j.cloud.platform.dto.ChangeAccountDTO;
import com.mall4j.cloud.platform.mapper.SysUserMapper;
import com.mall4j.cloud.platform.model.SysUser;
import com.mall4j.cloud.platform.service.SysUserAccountService;
import com.mall4j.cloud.platform.vo.SysUserVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import java.util.Objects;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;

/**
 * @author lhd
 * @date 2020/12/22
 */
@Service
public class SysUserAccountServiceImpl implements SysUserAccountService {

	@Resource
	private SysUserMapper sysUserMapper;
	@Autowired
	private AccountFeignClient accountFeignClient;

    @Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
    public ServerResponseEntity<Void> save(ChangeAccountDTO changeAccountDTO) {
		SysUserVO employee = lockEmployee(changeAccountDTO);
		if (!Objects.equals(employee.getStatus(), 1)) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "status", "已停用员工不能创建账号，请先启用员工");
		AuthAccountDTO authAccountDTO = getAuthAccountDTO(changeAccountDTO);
		authAccountDTO.setCreateIp(IpHelper.getIpAddr());
		authAccountDTO.setIsAdmin(0);
		// 保存
		ServerResponseEntity<Long> serverResponseEntity = accountFeignClient.save(authAccountDTO);
		if (!serverResponseEntity.isSuccess()) {
			throw ApiV1Exception.rejected(serverResponseEntity.getCode());
		}
		SysUser sysUser = new SysUser();
		sysUser.setSysUserId(changeAccountDTO.getUserId());
		sysUser.setHasAccount(1);
		sysUser.setStatus(changeAccountDTO.getStatus());
		sysUserMapper.update(sysUser);
        sysUserMapper.audit(employee.getSysUserId(),AuthUserContext.get().getUserId(),"ACCOUNT_CREATE",employee.getVersion()+1);
		return ServerResponseEntity.success();
    }

	@Override
	@GlobalTransactional(rollbackFor = Exception.class)
	@Transactional(rollbackFor = Exception.class)
	public ServerResponseEntity<Void> update(ChangeAccountDTO changeAccountDTO) {
		SysUserVO employee = lockEmployee(changeAccountDTO);
		if (!Objects.equals(employee.getStatus(), 1) && Objects.equals(changeAccountDTO.getStatus(), 1)) {
			throw ApiV1Exception.fieldError("VALIDATION_FAILED", "status", "已停用员工不能通过账号编辑重新启用，请先启用员工");
		}
		AuthAccountDTO authAccountDTO = getAuthAccountDTO(changeAccountDTO);
		// Account and employee enabled state change in the same global transaction.
		ServerResponseEntity<Void> serverResponseEntity = accountFeignClient.update(authAccountDTO);
		if (!serverResponseEntity.isSuccess()) {
			throw ApiV1Exception.rejected(serverResponseEntity.getCode());
		}
		SysUser employeeUpdate = new SysUser(); employeeUpdate.setSysUserId(employee.getSysUserId());
		employeeUpdate.setStatus(changeAccountDTO.getStatus()); sysUserMapper.update(employeeUpdate);
        sysUserMapper.audit(employee.getSysUserId(),AuthUserContext.get().getUserId(),"ACCOUNT_UPDATE",employee.getVersion()+1);

		return ServerResponseEntity.success();
	}

	private SysUserVO lockEmployee(ChangeAccountDTO request) {
		if (!Objects.equals(request.getStatus(), 0) && !Objects.equals(request.getStatus(), 1)) {
			throw ApiV1Exception.fieldError("VALIDATION_FAILED", "status", "账号状态只能为0或1");
		}
		SysUserVO employee = sysUserMapper.lockByUserId(request.getUserId());
		if (employee == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (request.getVersion() == null || !Objects.equals(request.getVersion(), employee.getVersion())) throw ApiV1Exception.rejected("VERSION_CONFLICT");
		return employee;
	}

	@Override
	public ServerResponseEntity<AuthAccountVO> getByUserIdAndSysType(Long userId, Integer sysType) {
		var result = accountFeignClient.getByUserIdAndSysType(userId,sysType,null);
        if (result != null && result.isSuccess() && result.getData() != null) result.getData().setVersion(sysUserMapper.getByUserId(userId).getVersion());
        return result;
	}

	private AuthAccountDTO getAuthAccountDTO(ChangeAccountDTO changeAccountDTO) {
		AuthAccountDTO authAccountDTO = new AuthAccountDTO();
		UserInfoInTokenBO userInfoInTokenBO = AuthUserContext.get();
		authAccountDTO.setPassword(changeAccountDTO.getPassword());
		authAccountDTO.setUsername(changeAccountDTO.getUsername());
		authAccountDTO.setStatus(changeAccountDTO.getStatus());
		authAccountDTO.setSysType(userInfoInTokenBO.getSysType());
		authAccountDTO.setTenantId(userInfoInTokenBO.getTenantId());
		authAccountDTO.setUserId(changeAccountDTO.getUserId());
		return authAccountDTO;
	}

}
