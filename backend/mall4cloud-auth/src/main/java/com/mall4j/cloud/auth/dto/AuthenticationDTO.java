package com.mall4j.cloud.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 用于登陆传递账号密码
 *
 * @author FrozenWatermelon
 * @date 2020/7/1
 */
public class AuthenticationDTO {

	/**
	 * 用户名
	 */
	@NotBlank(message = "principal不能为空")
	@Size(max = 32, message = "principal长度不能超过32位")
	@Schema(description = "用户名" , requiredMode = Schema.RequiredMode.REQUIRED)
	protected String principal;

	/**
	 * 密码
	 */
	@NotBlank(message = "credentials不能为空")
	@Size(min = 4, max = 20, message = "credentials长度须为4至20位")
	@Schema(description = "一般用作密码" , requiredMode = Schema.RequiredMode.REQUIRED)
	protected String credentials;

	/**
	 * sysType 参考SysTypeEnum
	 */
	@NotNull(message = "sysType不能为空")
	@Min(value = 0, message = "sysType仅支持0、1或2")
	@Max(value = 2, message = "sysType仅支持0、1或2")
	@Schema(description = "系统类型 0.普通用户系统 1.商家端" , requiredMode = Schema.RequiredMode.REQUIRED)
	protected Integer sysType;

	@Size(min = 1, max = 4096, message = "captchaVerification长度须为1至4096位")
	@Pattern(regexp = "\\S+", message = "captchaVerification不能为空白")
	@Schema(description = "触发图形校验时必填", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
	protected String captchaVerification;

	public String getPrincipal() {
		return principal;
	}

	public void setPrincipal(String principal) {
		this.principal = principal;
	}

	public String getCredentials() {
		return credentials;
	}

	public void setCredentials(String credentials) {
		this.credentials = credentials;
	}

	public Integer getSysType() {
		return sysType;
	}

	public void setSysType(Integer sysType) {
		this.sysType = sysType;
	}

	public String getCaptchaVerification() {
		return captchaVerification;
	}

	public void setCaptchaVerification(String captchaVerification) {
		this.captchaVerification = captchaVerification;
	}

	@Override
	public String toString() {
		return "AuthenticationDTO{" +
				"principal='[REDACTED]'" +
				", credentials='[REDACTED]'" +
				", captchaVerification='[REDACTED]'" +
				", sysType=" + sysType +
				'}';
	}
}
