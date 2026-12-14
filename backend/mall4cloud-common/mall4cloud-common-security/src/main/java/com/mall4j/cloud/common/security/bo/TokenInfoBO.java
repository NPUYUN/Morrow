package com.mall4j.cloud.common.security.bo;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;

/**
 * token信息，该信息存在redis中
 *
 * @author FrozenWatermelon
 * @date 2020/7/2
 */
public class TokenInfoBO {

	/**
	 * 保存在token信息里面的用户信息
	 */
	private UserInfoInTokenBO userInfoInToken;

	private String accessToken;

	private String refreshToken;

	/**
	 * 在多少秒后过期
	 */
	private Integer expiresIn;

	private Integer refreshExpiresIn;

	private Integer sysType;

	public UserInfoInTokenBO getUserInfoInToken() {
		return userInfoInToken;
	}

	public void setUserInfoInToken(UserInfoInTokenBO userInfoInToken) {
		this.userInfoInToken = userInfoInToken;
	}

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
		return "TokenInfoBO{userInfoInToken=" + userInfoInToken
				+ ", accessToken='[REDACTED]', refreshToken='[REDACTED]', expiresIn=" + expiresIn
				+ ", refreshExpiresIn=" + refreshExpiresIn + ", sysType=" + sysType + '}';
	}

}
