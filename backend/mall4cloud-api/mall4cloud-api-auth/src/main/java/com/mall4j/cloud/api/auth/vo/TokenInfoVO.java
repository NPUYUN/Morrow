package com.mall4j.cloud.api.auth.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * token信息，该信息用户返回给前端，前端请求携带accessToken进行用户校验
 *
 * @author FrozenWatermelon
 * @date 2020/7/2
 */
public class TokenInfoVO {

	@Schema(description = "accessToken" )
	private String accessToken;

	@Schema(description = "refreshToken" )
	private String refreshToken;

	@Schema(description = "在多少秒后过期" )
	private Integer expiresIn;

	/** Remaining refresh token lifetime in seconds. */
	@Schema(description = "刷新Token剩余有效秒数，最长604800")
	private Integer refreshExpiresIn;

	/** Authenticated system type from the server-side session. */
	@Schema(description = "经服务端认证的身份：0消费者、1商家、2平台")
	private Integer sysType;

	public String getAccessToken() {
		return accessToken;
	}

	public void setAccessToken(String accessToken) {
		this.accessToken = accessToken;
	}

	public String getRefreshToken() {
		return refreshToken;
	}

	public void setRefreshToken(String refreshToken) {
		this.refreshToken = refreshToken;
	}

	public Integer getExpiresIn() {
		return expiresIn;
	}

	public void setExpiresIn(Integer expiresIn) {
		this.expiresIn = expiresIn;
	}

	public Integer getRefreshExpiresIn() {
		return refreshExpiresIn;
	}

	public void setRefreshExpiresIn(Integer refreshExpiresIn) {
		this.refreshExpiresIn = refreshExpiresIn;
	}

	public Integer getSysType() {
		return sysType;
	}

	public void setSysType(Integer sysType) {
		this.sysType = sysType;
	}

	@Override
	public String toString() {
		return "TokenInfoVO{accessToken='[REDACTED]', refreshToken='[REDACTED]', expiresIn=" + expiresIn
				+ ", refreshExpiresIn=" + refreshExpiresIn + ", sysType=" + sysType + '}';
	}

}
