package com.mall4j.cloud.auth.controller;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.vo.TokenInfoVO;
import com.mall4j.cloud.auth.dto.UpdatePasswordDTO;
import com.mall4j.cloud.auth.dto.PasswordResetRequest;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.auth.service.SmsCodeService;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.auth.model.AuthAccount;
import com.mall4j.cloud.auth.constant.AuthAccountStatusEnum;
import com.mall4j.cloud.auth.service.AuthAccountService;
import com.mall4j.cloud.auth.service.LoginCredentialPolicy;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

/**
 * @author FrozenWatermelon
 * @date 2021/01/29
 */
@RestController
@Tag(name = "密码")
public class PasswordController {

	@Autowired
	private TokenStore tokenStore;

	@Autowired
	private AuthAccountService authAccountService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private SmsCodeService smsCodeService;

	@PutMapping("/update_password")
	@Operation(summary = "更新密码" , description = "更新当前用户的密码, 更新密码之后要退出登录，清理token")
	public ServerResponseEntity<TokenInfoVO> updatePassword(@Valid @RequestBody UpdatePasswordDTO updatePasswordDTO) {
		UserInfoInTokenBO userInfoInToken = AuthUserContext.get();
		AuthAccount authAccount = authAccountService.getByUserIdAndType(userInfoInToken.getUserId(), userInfoInToken.getSysType());
		if (!passwordEncoder.matches(updatePasswordDTO.getOldPassword(), authAccount.getPassword())) {
			throw ApiV1Exception.rejected("PASSWORD_INCORRECT");
		}
		String passwordError = LoginCredentialPolicy.validateCredentials(
				authAccount.getUsername(), updatePasswordDTO.getNewPassword(), userInfoInToken.getSysType());
		if (passwordError != null) {
			throw ApiV1Exception.fieldError("VALIDATION_FAILED", "newPassword", passwordError);
		}
		authAccountService.updatePassword(userInfoInToken.getUserId(), userInfoInToken.getSysType(), updatePasswordDTO.getNewPassword());
		authAccountService.clearLoginProtection(authAccount.getUsername(), userInfoInToken.getSysType());
		tokenStore.deleteAllToken(userInfoInToken.getSysType().toString(), userInfoInToken.getUid());
		return ServerResponseEntity.success();
	}

	@PostMapping("/ua/password/reset")
	@Operation(summary = "通过短信重设消费者密码")
	public ServerResponseEntity<Void> resetConsumerPassword(@RequestBody PasswordResetRequest request) {
		if (!request.getUnknownFields().isEmpty()) field(request.getUnknownFields().get(0), "请求包含未定义字段");
		if (!com.mall4j.cloud.common.util.PrincipalUtil.isMobile(request.getPhone())) field("phone", "手机号格式不正确");
		if (request.getSmsRequestId() == null || !request.getSmsRequestId().matches("^[A-Za-z0-9_-]{1,80}$")) {
			field("smsRequestId", "短信请求编号格式不正确");
		}
		if (request.getCode() == null || !request.getCode().matches("^[0-9]{6}$")) field("code", "短信验证码须为6位数字");
		String passwordError = com.mall4j.cloud.auth.service.ConsumerCredentialPolicy
				.validatePassword(request.getPhone(), request.getNewPassword());
		if (passwordError != null) field("newPassword", passwordError);

		AuthAccount account = authAccountService.getAccountByInputUserName(request.getPhone(),
				com.mall4j.cloud.api.auth.constant.SysTypeEnum.ORDINARY.value());
		if (account == null || !Integer.valueOf(AuthAccountStatusEnum.ENABLE.value()).equals(account.getStatus())) {
			throw ApiV1Exception.rejected("NOT_FOUND");
		}
		SmsCodeConsumeRequest sms = new SmsCodeConsumeRequest();
		sms.setPhone(request.getPhone());
		sms.setScene("RESET_PASSWORD");
		sms.setRequestId(request.getSmsRequestId());
		sms.setCode(request.getCode());
		smsCodeService.consume(sms);
		if (authAccountService.updatePassword(account.getUserId(),
				com.mall4j.cloud.api.auth.constant.SysTypeEnum.ORDINARY.value(), request.getNewPassword()) != 1) {
			throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
		}
		authAccountService.clearLoginProtection(request.getPhone(), account.getSysType());
		tokenStore.deleteAllToken(Integer.toString(com.mall4j.cloud.api.auth.constant.SysTypeEnum.ORDINARY.value()), account.getUid());
		return ServerResponseEntity.success();
	}

	private void field(String name, String message) {
		throw ApiV1Exception.fieldError("VALIDATION_FAILED", name, message);
	}


}
