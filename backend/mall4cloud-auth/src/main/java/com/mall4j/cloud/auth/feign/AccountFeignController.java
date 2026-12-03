package com.mall4j.cloud.auth.feign;

import cn.hutool.core.util.StrUtil;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.auth.dto.SmsCodeConsumeDTO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.auth.vo.AuthAccountVO;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.auth.mapper.AdminScopeGuardMapper;
import com.mall4j.cloud.auth.model.AuthAccount;
import com.mall4j.cloud.auth.service.AuthAccountService;
import com.mall4j.cloud.auth.service.LoginCredentialPolicy;
import com.mall4j.cloud.auth.service.SmsCodeService;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.security.bo.AuthAccountInVerifyBO;
import com.mall4j.cloud.common.security.constant.InputUserNameEnum;
import com.mall4j.cloud.api.auth.vo.TokenInfoVO;
import com.mall4j.cloud.api.rbac.dto.AdminRoleSafetyRequest;
import com.mall4j.cloud.api.rbac.feign.AdminRoleSafetyFeignClient;
import com.mall4j.cloud.common.util.PrincipalUtil;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DuplicateKeyException;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

/**
 * @author FrozenWatermelon
 * @date 2020/9/22
 */
@RestController
public class AccountFeignController implements AccountFeignClient {
    private static final Logger LOG = LoggerFactory.getLogger(AccountFeignController.class);

    @Autowired
    private AuthAccountMapper authAccountMapper;

    @Autowired
    private AdminScopeGuardMapper adminScopeGuardMapper;

    @Autowired
    private AdminRoleSafetyFeignClient adminRoleSafetyFeignClient;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TokenStore tokenStore;

    @Autowired
    private AuthAccountService authAccountService;

    @Autowired
    private SegmentFeignClient segmentFeignClient;

    @Autowired
    private SmsCodeService smsCodeService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ServerResponseEntity<Long> save(AuthAccountDTO authAccountDTO) {
        if (StrUtil.isBlank(authAccountDTO.getPassword())) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "password", "密码不能为空");
        }
        ServerResponseEntity<Long> segmentIdResponse = segmentFeignClient.getSegmentId("mall4cloud-auth-account");
        if (!segmentIdResponse.isSuccess()) {
            throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        }

        ServerResponseEntity<AuthAccount> verify = verify(authAccountDTO);
        if (!verify.isSuccess()) {
            return ServerResponseEntity.transform(verify);
        }
        AuthAccount data = verify.getData();
        data.setUid(segmentIdResponse.getData());
        try {
            authAccountMapper.save(data);
        }
        catch (DuplicateKeyException exception) {
            if (Objects.equals(data.getSysType(), SysTypeEnum.ORDINARY.value())) {
                throw ApiV1Exception.rejected("PHONE_ALREADY_REGISTERED");
            }
            throw ApiV1Exception.rejected("RESOURCE_CONFLICT");
        }

        return ServerResponseEntity.success(data.getUid());
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public ServerResponseEntity<Void> update(AuthAccountDTO authAccountDTO) {
        AuthAccount previous = authAccountMapper.getByUserIdAndScope(authAccountDTO.getUserId(), authAccountDTO.getSysType(), authAccountDTO.getTenantId());
        if (previous == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (authAccountDTO.getStatus() != null && !Objects.equals(previous.getStatus(), authAccountDTO.getStatus())) {
            if (!Objects.equals(previous.getSysType(), SysTypeEnum.ORDINARY.value())) {
                touchScope(previous.getSysType(), previous.getTenantId());
            }
            protectLastEnabledAdmin(previous, authAccountDTO.getStatus());
        }
        ServerResponseEntity<AuthAccount> verify = verify(authAccountDTO);
        if (!verify.isSuccess()) {
            return ServerResponseEntity.transform(verify);
        }
        authAccountMapper.updateAccountInfo(verify.getData());
        if (previous != null && shouldRevokeSessions(previous, authAccountDTO)) {
            tokenStore.deleteAllToken(previous.getSysType().toString(), previous.getUid());
            if (!Objects.equals(previous.getUsername(), authAccountDTO.getUsername())) {
                authAccountService.clearLoginProtection(previous.getUsername(), previous.getSysType());
            }
            if (authAccountDTO.getUsername() != null) {
                authAccountService.clearLoginProtection(authAccountDTO.getUsername(), authAccountDTO.getSysType());
            }
        }
        return ServerResponseEntity.success();
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public ServerResponseEntity<Void> updateAuthAccountStatus(AuthAccountDTO authAccountDTO) {
        if (Objects.isNull(authAccountDTO.getStatus())) {
            throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        }
        AuthAccount previous = authAccountMapper.getByUserIdAndScope(authAccountDTO.getUserId(), authAccountDTO.getSysType(), authAccountDTO.getTenantId());
        if (previous == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (!Objects.equals(previous.getSysType(), SysTypeEnum.ORDINARY.value())) {
            touchScope(previous.getSysType(), previous.getTenantId());
        }
        protectLastEnabledAdmin(previous, authAccountDTO.getStatus());
        AuthAccount authAccount = BeanUtil.map(authAccountDTO, AuthAccount.class);
        authAccountMapper.updateAccountInfo(authAccount);
        if (previous != null && !Objects.equals(authAccountDTO.getStatus(), 1)) {
            tokenStore.deleteAllToken(previous.getSysType().toString(), previous.getUid());
            authAccountService.clearLoginProtection(previous.getUsername(), previous.getSysType());
        }
        return ServerResponseEntity.success();
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public ServerResponseEntity<Void> deleteByUserIdAndSysType(AuthAccountDTO request) {
        if (request == null || request.getUserId() == null || request.getSysType() == null) throw ApiV1Exception.rejected("VALIDATION_FAILED");
        AuthAccount previous = authAccountMapper.getByUserIdAndScope(request.getUserId(), request.getSysType(), request.getTenantId());
        if (previous == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (!Objects.equals(previous.getSysType(), SysTypeEnum.ORDINARY.value())) {
            touchScope(previous.getSysType(), previous.getTenantId());
        }
        protectLastEnabledAdmin(previous, -1);
        authAccountMapper.deleteByUserIdAndSysType(request.getUserId(), request.getSysType(), request.getTenantId());
        if (previous != null) {
            tokenStore.deleteAllToken(previous.getSysType().toString(), previous.getUid());
        }
        return ServerResponseEntity.success();
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public ServerResponseEntity<Void> touchAdminScope(Integer sysType, Long tenantId) {
        if (sysType == null || !Objects.equals(sysType, SysTypeEnum.MULTISHOP.value())
                && !Objects.equals(sysType, SysTypeEnum.PLATFORM.value())) throw ApiV1Exception.rejected("FORBIDDEN");
        if (Objects.equals(sysType, SysTypeEnum.MULTISHOP.value()) && (tenantId == null || tenantId <= 0)
                || Objects.equals(sysType, SysTypeEnum.PLATFORM.value()) && tenantId != null) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        touchScope(sysType, tenantId);
        return ServerResponseEntity.success();
    }

    private void touchScope(Integer sysType, Long tenantId) {
        try {
            adminScopeGuardMapper.touch(sysType, tenantId);
        } catch (RuntimeException exception) {
            // Log code locations and types only. Exception messages can contain SQL
            // or request values, and must not enter diagnostic logs or responses.
            java.util.List<String> causeTypes = new java.util.ArrayList<>();
            Throwable root = exception;
            for (int depth = 0; root != null && depth < 8; depth++) {
                causeTypes.add(root.getClass().getName());
                if (root.getCause() == null || root.getCause() == root) break;
                root = root.getCause();
            }
            String frames = root == null ? "[]" : java.util.Arrays.stream(root.getStackTrace())
                    .limit(5).map(StackTraceElement::toString).collect(java.util.stream.Collectors.joining(";"));
            LOG.error("Admin scope serialization failed causeTypes={} rootFrames={}", causeTypes, frames);
            throw exception;
        }
    }

    @Override
    public ServerResponseEntity<Long> countEnabledSystemAdmins(Integer sysType, Long tenantId) {
        validateAdminScope(sysType, tenantId);
        return ServerResponseEntity.success(authAccountMapper.countEnabledSystemAdmins(sysType, tenantId));
    }

    @Override
    public ServerResponseEntity<Boolean> isSystemAdmin(Long userId, Integer sysType, Long tenantId) {
        validateAdminScope(sysType, tenantId);
        return ServerResponseEntity.success(authAccountMapper.isSystemAdmin(userId, sysType, tenantId));
    }

    @Override
    public ServerResponseEntity<java.util.List<Long>> listEnabledAccountIds(AuthAccountDTO request) {
        if (request == null || request.getSysType() == null || request.getUserIds() == null
                || request.getUserIds().isEmpty()) return ServerResponseEntity.success(java.util.List.of());
        return ServerResponseEntity.success(authAccountMapper.listEnabledAccountIds(
                request.getUserIds(), request.getSysType(), request.getTenantId()));
    }

    @Override
    public ServerResponseEntity<AuthAccountVO> getByUserIdAndSysType(Long userId, Integer sysType, Long tenantId) {
        AuthAccount authAccount = authAccountMapper.getByUserIdAndScope(userId, sysType, tenantId);
        if (authAccount == null) throw ApiV1Exception.rejected("NOT_FOUND");
        return ServerResponseEntity.success(BeanUtil.map(authAccount, AuthAccountVO.class));
    }

    private void validateAdminScope(Integer sysType, Long tenantId) {
        if (Objects.equals(sysType, SysTypeEnum.MULTISHOP.value()) && tenantId != null && tenantId > 0) return;
        if (Objects.equals(sysType, SysTypeEnum.PLATFORM.value()) && tenantId == null) return;
        throw ApiV1Exception.rejected("FORBIDDEN");
    }

    @Override
    public ServerResponseEntity<TokenInfoVO> storeTokenAndGetVo(UserInfoInTokenBO userInfoInTokenBO) {
        return ServerResponseEntity.success(tokenStore.storeAndGetVo(userInfoInTokenBO));
    }

    @Override
    public ServerResponseEntity<AuthAccountVO> getByUsernameAndSysType(String username, SysTypeEnum sysType) {
        return ServerResponseEntity.success(authAccountMapper.getByUsernameAndSysType(username, sysType.value()));
    }

    private ServerResponseEntity<AuthAccount> verify(AuthAccountDTO authAccountDTO) {
		boolean consumer = Objects.equals(authAccountDTO.getSysType(), SysTypeEnum.ORDINARY.value());
		String principalError = LoginCredentialPolicy.validatePrincipal(authAccountDTO.getUsername(), authAccountDTO.getSysType());
		if (principalError != null) {
			throw ApiV1Exception.fieldError("VALIDATION_FAILED", "username", principalError);
		}
		if (StrUtil.isNotBlank(authAccountDTO.getPassword())) {
			String passwordError = LoginCredentialPolicy.validateCredentials(
					authAccountDTO.getUsername(), authAccountDTO.getPassword(), authAccountDTO.getSysType());
			if (passwordError != null) {
				throw ApiV1Exception.fieldError("VALIDATION_FAILED", "password", passwordError);
			}
		}

        Integer accountType = consumer ? InputUserNameEnum.PHONE.value() : InputUserNameEnum.USERNAME.value();
        AuthAccountInVerifyBO userNameBo = authAccountMapper.getAuthAccountInVerifyByInputUserName(accountType, authAccountDTO.getUsername(), authAccountDTO.getSysType());
        if (userNameBo != null && !Objects.equals(userNameBo.getUserId(), authAccountDTO.getUserId())) {
            if (consumer) throw ApiV1Exception.rejected("PHONE_ALREADY_REGISTERED");
            return ServerResponseEntity.showFailMsg("用户名已存在，请更换用户名再次尝试");
        }

        AuthAccount authAccount = BeanUtil.map(authAccountDTO, AuthAccount.class);

        if (StrUtil.isNotBlank(authAccount.getPassword())) {
            authAccount.setPassword(passwordEncoder.encode(authAccount.getPassword()));
        }

        return ServerResponseEntity.success(authAccount);
    }

    private boolean shouldRevokeSessions(AuthAccount previous, AuthAccountDTO changed) {
        return (changed.getStatus() != null && !Objects.equals(changed.getStatus(), 1))
                || (changed.getUsername() != null && !Objects.equals(previous.getUsername(), changed.getUsername()))
                || StrUtil.isNotBlank(changed.getPassword());
    }

    private void protectLastEnabledAdmin(AuthAccount previous, Integer nextStatus) {
        if (!Objects.equals(previous.getStatus(), 1) || Objects.equals(nextStatus, 1)
                || Objects.equals(previous.getSysType(), SysTypeEnum.ORDINARY.value())) return;
        AdminRoleSafetyRequest request = new AdminRoleSafetyRequest();
        request.setUserId(previous.getUserId()); request.setSysType(previous.getSysType());
        request.setTenantId(previous.getTenantId());
        ServerResponseEntity<Boolean> response = adminRoleSafetyFeignClient.isLastEnabledAdmin(request);
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if (Boolean.TRUE.equals(response.getData())) throw ApiV1Exception.rejected("LAST_ADMIN_PROTECTED");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ServerResponseEntity<Void> updateUserInfoByUserIdAndSysType(UserInfoInTokenBO userInfoInTokenBO, Long userId, Integer sysType) {
        AuthAccount byUserIdAndType = authAccountMapper.getByUserIdAndType(userId, sysType);
        userInfoInTokenBO.setUid(byUserIdAndType.getUid());
        tokenStore.updateUserInfoByUidAndAppId(byUserIdAndType.getUid(), sysType.toString(), userInfoInTokenBO);
        AuthAccount authAccount = BeanUtil.map(userInfoInTokenBO, AuthAccount.class);
        int res = authAccountMapper.updateUserInfoByUserId(authAccount, userId, sysType);
        if (res != 1) {
            throw new Mall4cloudException("用户信息错误，更新失败");
        }
        return ServerResponseEntity.success();
    }

    @Override
    public ServerResponseEntity<AuthAccountVO> getMerchantInfoByTenantId(Long tenantId) {
        AuthAccountVO authAccountVO = authAccountMapper.getMerchantInfoByTenantId(tenantId);
        return ServerResponseEntity.success(authAccountVO);
    }

    @Override
    public ServerResponseEntity<Void> updateShopPassword(AuthAccountDTO authAccountDTO) {
        AuthAccount previous = authAccountMapper.getByUserIdAndType(authAccountDTO.getUserId(), authAccountDTO.getSysType());
        if (StrUtil.isNotBlank(authAccountDTO.getPassword())) {
            String passwordError = LoginCredentialPolicy.validateCredentials(
                    previous == null ? null : previous.getUsername(), authAccountDTO.getPassword(), authAccountDTO.getSysType());
            if (passwordError != null) {
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "password", passwordError);
            }
            authAccountDTO.setPassword(passwordEncoder.encode(authAccountDTO.getPassword()));
        }
        authAccountMapper.updatePassword(authAccountDTO.getUserId(), authAccountDTO.getSysType(), authAccountDTO.getPassword());
        if (previous != null && StrUtil.isNotBlank(authAccountDTO.getPassword())) {
            tokenStore.deleteAllToken(previous.getSysType().toString(), previous.getUid());
        }
        return ServerResponseEntity.success();
    }

    @Override
    public ServerResponseEntity<Void> consumeSmsCode(SmsCodeConsumeDTO request) {
        if (request == null) throw ApiV1Exception.rejected("SMS_CODE_INVALID");
        SmsCodeConsumeRequest consume = new SmsCodeConsumeRequest();
        consume.setPhone(request.getPhone());
        consume.setScene(request.getScene());
        consume.setRequestId(request.getRequestId());
        consume.setCode(request.getCode());
        smsCodeService.consume(consume);
        return ServerResponseEntity.success();
    }
}
