package com.mall4j.cloud.auth.manager;

import cn.hutool.core.codec.Base64;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.security.bo.TokenInfoBO;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.api.auth.vo.TokenInfoVO;
import com.mall4j.cloud.common.util.PrincipalUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * token管理 1. 登陆返回token 2. 刷新token 3. 清除用户过去token 4. 校验token
 *
 * @author FrozenWatermelon
 * @date 2020/7/2
 */
@Component
@RefreshScope
public class TokenStore {

	private static final Logger logger = LoggerFactory.getLogger(TokenStore.class);
	private static final int ACCESS_TOKEN_TTL_SECONDS = 30 * 60;
	private static final int REFRESH_TOKEN_TTL_SECONDS = 7 * 24 * 60 * 60;
	private static final DefaultRedisScript<Long> ROTATE_REFRESH_TOKEN = new DefaultRedisScript<>(
			"if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end "
					+ "if redis.call('GET', KEYS[3]) ~= ARGV[7] then return 0 end "
					+ "if redis.call('EXISTS', KEYS[2]) ~= 1 or redis.call('EXISTS', KEYS[3]) ~= 1 "
					+ "or redis.call('SISMEMBER', KEYS[6], ARGV[2]) ~= 1 then return 0 end "
					+ "redis.call('DEL', KEYS[1], KEYS[2], KEYS[3], KEYS[4], KEYS[5]) "
					+ "redis.call('SREM', KEYS[6], ARGV[2]); "
					+ "redis.call('SET', KEYS[7], ARGV[3], 'EX', ARGV[5]); "
					+ "redis.call('SET', KEYS[8], '1', 'EX', ARGV[5]); "
					+ "redis.call('SET', KEYS[9], ARGV[7], 'EX', ARGV[5]); "
					+ "redis.call('SET', KEYS[10], ARGV[7], 'EX', ARGV[6]); "
					+ "redis.call('SET', KEYS[11], '1', 'EX', ARGV[6]); "
					+ "redis.call('SADD', KEYS[6], ARGV[4]); redis.call('EXPIRE', KEYS[6], ARGV[5]); return 1",
			Long.class);
	private static final DefaultRedisScript<Long> REVOKE_ALL_TOKENS = new DefaultRedisScript<>(
			"local pairs = redis.call('SMEMBERS', KEYS[1]); "
					+ "for _, pair in ipairs(pairs) do "
					+ "local access, refresh = string.match(pair, '^([^:]+):([^:]+)$'); "
					+ "if access and refresh then redis.call('DEL', ARGV[1] .. access, ARGV[2] .. access, "
					+ "ARGV[3] .. refresh, ARGV[4] .. refresh, ARGV[5] .. refresh) end end "
					+ "redis.call('DEL', KEYS[1]); return #pairs",
			Long.class);

	private final RedisTemplate<Object, Object> redisTemplate;

	private final RedisSerializer<Object> redisSerializer;

	private final StringRedisTemplate stringRedisTemplate;

	public TokenStore(RedisTemplate<Object, Object> redisTemplate, RedisSerializer<Object> redisSerializer,
			StringRedisTemplate stringRedisTemplate) {
		this.redisTemplate = redisTemplate;
		this.redisSerializer = redisSerializer;
		this.stringRedisTemplate = stringRedisTemplate;
	}

	/**
	 * 将用户的部分信息存储在token中，并返回token信息
	 * @param userInfoInToken 用户在token中的信息
	 * @return token信息
	 */
	public TokenInfoBO storeAccessToken(UserInfoInTokenBO userInfoInToken) {
		TokenInfoBO tokenInfoBO = new TokenInfoBO();
		String accessToken = IdUtil.simpleUUID();
		String refreshToken = IdUtil.simpleUUID();

		tokenInfoBO.setUserInfoInToken(userInfoInToken);
		int accessExpiresIn = getAccessTokenExpiresIn(userInfoInToken.getSysType());
		int refreshExpiresIn = getRefreshTokenExpiresIn(userInfoInToken.getSysType());
		tokenInfoBO.setExpiresIn(accessExpiresIn);
		tokenInfoBO.setRefreshExpiresIn(refreshExpiresIn);
		tokenInfoBO.setSysType(userInfoInToken.getSysType());

		String uidToAccessKeyStr = getUidToAccessKey(getApprovalKey(userInfoInToken));
		String accessKeyStr = getAccessKey(accessToken);
		String refreshToAccessKeyStr = getRefreshToAccessKey(refreshToken);

		// 一个用户会登陆很多次，每次登陆的token都会存在 uid_to_access里面
		// 但是每次保存都会更新这个key的时间，而key里面的token有可能会过期，过期就要移除掉
		List<String> existsAccessTokens = new ArrayList<>();
		// 新的token数据
		existsAccessTokens.add(accessToken + StrUtil.COLON + refreshToken);

		Long size = redisTemplate.opsForSet().size(uidToAccessKeyStr);
		if (size != null && size != 0) {
			Set<String> tokenInfoBoList = stringRedisTemplate.opsForSet().members(uidToAccessKeyStr);
			if (tokenInfoBoList != null) {
				for (String accessTokenWithRefreshToken : tokenInfoBoList) {
					String[] accessTokenWithRefreshTokenArr = accessTokenWithRefreshToken.split(StrUtil.COLON);
					String refreshTokenData = accessTokenWithRefreshTokenArr[1];
					if (!BooleanUtil.isTrue(stringRedisTemplate.hasKey(getRefreshToAccessKey(refreshTokenData)))) {
						stringRedisTemplate.opsForSet().remove(uidToAccessKeyStr, accessTokenWithRefreshToken);
					}
				}
			}
		}

		redisTemplate.executePipelined((RedisCallback<Object>) connection -> {

			long expiresIn = refreshExpiresIn;

			byte[] uidKey = uidToAccessKeyStr.getBytes(StandardCharsets.UTF_8);
			byte[] refreshKey = refreshToAccessKeyStr.getBytes(StandardCharsets.UTF_8);
			byte[] accessKey = accessKeyStr.getBytes(StandardCharsets.UTF_8);

			for (String existsAccessToken : existsAccessTokens) {
				connection.sAdd(uidKey, existsAccessToken.getBytes(StandardCharsets.UTF_8));
			}

			// 通过uid + sysType 保存access_token，当需要禁用用户的时候，可以根据uid + sysType 禁用用户
			connection.expire(uidKey, expiresIn);

			// 通过refresh_token获取用户的access_token从而刷新token
			connection.setEx(refreshKey, refreshExpiresIn, accessToken.getBytes(StandardCharsets.UTF_8));
			connection.setEx(getRefreshExpiryKey(refreshToken).getBytes(StandardCharsets.UTF_8), refreshExpiresIn,
					"1".getBytes(StandardCharsets.UTF_8));
			connection.setEx(getRefreshIdentityKey(refreshToken).getBytes(StandardCharsets.UTF_8), refreshExpiresIn,
					Objects.requireNonNull(redisSerializer.serialize(userInfoInToken)));
			connection.setEx(getAccessExpiryKey(accessToken).getBytes(StandardCharsets.UTF_8), accessExpiresIn,
					"1".getBytes(StandardCharsets.UTF_8));

			// 通过access_token保存用户的租户id，用户id，uid
			connection.setEx(accessKey, accessExpiresIn,
					Objects.requireNonNull(redisSerializer.serialize(userInfoInToken)));

			return null;
		});

		// 返回给前端是加密的token
		tokenInfoBO.setAccessToken(encryptToken(accessToken, userInfoInToken.getSysType()));
		tokenInfoBO.setRefreshToken(encryptToken(refreshToken, userInfoInToken.getSysType()));

		return tokenInfoBO;
	}

	private int getAccessTokenExpiresIn(int sysType) {
		// All three websites share the v1 access lifetime.
		return ACCESS_TOKEN_TTL_SECONDS;
	}

	private int getRefreshTokenExpiresIn(int sysType) {
		return REFRESH_TOKEN_TTL_SECONDS;
	}

	private int getMaximumEnvelopeAgeSeconds() {
		return REFRESH_TOKEN_TTL_SECONDS;
	}

	/**
	 * 根据accessToken 获取用户信息
	 * @param accessToken accessToken
	 * @param needDecrypt 是否需要解密
	 * @return 用户信息
	 */
	public ServerResponseEntity<UserInfoInTokenBO> getUserInfoByAccessToken(String accessToken, boolean needDecrypt) {
		if (StrUtil.isBlank(accessToken)) {
			return ServerResponseEntity.showFailMsg("accessToken is blank");
		}
		String realAccessToken;
		TokenPayload tokenPayload = null;
		if (needDecrypt) {
			ServerResponseEntity<TokenPayload> decryptTokenEntity = decryptToken(accessToken);
			if (!decryptTokenEntity.isSuccess()) {
				return ServerResponseEntity.transform(decryptTokenEntity);
			}
			tokenPayload = decryptTokenEntity.getData();
			if (!isSupportedSysType(tokenPayload.sysType)) {
				return ServerResponseEntity.showFailMsg("accessToken 无效");
			}
			realAccessToken = tokenPayload.token;
		}
		else {
			realAccessToken = accessToken;
		}
		UserInfoInTokenBO userInfoInTokenBO = (UserInfoInTokenBO) redisTemplate.opsForValue()
				.get(getAccessKey(realAccessToken));

		if (userInfoInTokenBO == null) {
			return ServerResponseEntity.showFailMsg("accessToken 已过期");
		}
		if (needDecrypt) {
			if (!Objects.equals(userInfoInTokenBO.getSysType(), tokenPayload.sysType)) {
				return ServerResponseEntity.showFailMsg("accessToken 无效");
			}
			if (!BooleanUtil.isTrue(stringRedisTemplate.hasKey(getAccessExpiryKey(realAccessToken)))) {
				return ServerResponseEntity.showFailMsg("accessToken 已过期");
			}
		}
		return ServerResponseEntity.success(userInfoInTokenBO);
	}

	/**
	 * 刷新token，并返回新的token
	 * @param refreshToken
	 * @return
	 */
	public ServerResponseEntity<TokenInfoBO> refreshToken(String refreshToken) {
		if (StrUtil.isBlank(refreshToken)) {
			throw ApiV1Exception.rejected("A00009");
		}
		ServerResponseEntity<TokenPayload> decryptTokenEntity = decryptToken(refreshToken);
		if (!decryptTokenEntity.isSuccess()) {
			throw ApiV1Exception.rejected("A00009");
		}
		TokenPayload refreshPayload = decryptTokenEntity.getData();
		String realRefreshToken = refreshPayload.token;
		if (!isSupportedSysType(refreshPayload.sysType)
				|| !BooleanUtil.isTrue(stringRedisTemplate.hasKey(getRefreshExpiryKey(realRefreshToken)))) {
			throw ApiV1Exception.rejected("A00009");
		}
		String accessToken = stringRedisTemplate.opsForValue().get(getRefreshToAccessKey(realRefreshToken));

		if (StrUtil.isBlank(accessToken)) {
			throw ApiV1Exception.rejected("A00009");
		}
		UserInfoInTokenBO userInfoInTokenBO = (UserInfoInTokenBO) redisTemplate.opsForValue()
				.get(getRefreshIdentityKey(realRefreshToken));
		if (userInfoInTokenBO == null) {
			throw ApiV1Exception.rejected("A00009");
		}
		if (!Objects.equals(userInfoInTokenBO.getSysType(), refreshPayload.sysType)) {
			throw ApiV1Exception.rejected("A00009");
		}
		String uidKey = getUidToAccessKey(getApprovalKey(userInfoInTokenBO));
		String newAccessToken = IdUtil.simpleUUID();
		String newRefreshToken = IdUtil.simpleUUID();
		int accessExpiresIn = getAccessTokenExpiresIn(userInfoInTokenBO.getSysType());
		int refreshExpiresIn = getRefreshTokenExpiresIn(userInfoInTokenBO.getSysType());
		byte[] identity = Objects.requireNonNull(redisSerializer.serialize(userInfoInTokenBO));
		// Consume and replace the complete session in one operation. A concurrent logout
		// either revokes the replacement or removes the membership and prevents rotation.
		Long consumed = stringRedisTemplate.execute(ROTATE_REFRESH_TOKEN, RedisSerializer.byteArray(), null,
				List.of(getRefreshToAccessKey(realRefreshToken), getRefreshExpiryKey(realRefreshToken),
						getRefreshIdentityKey(realRefreshToken), getAccessKey(accessToken),
						getAccessExpiryKey(accessToken), uidKey, getRefreshToAccessKey(newRefreshToken),
						getRefreshExpiryKey(newRefreshToken), getRefreshIdentityKey(newRefreshToken),
						getAccessKey(newAccessToken), getAccessExpiryKey(newAccessToken)),
				accessToken.getBytes(StandardCharsets.UTF_8),
				(accessToken + StrUtil.COLON + realRefreshToken).getBytes(StandardCharsets.UTF_8),
				newAccessToken.getBytes(StandardCharsets.UTF_8),
				(newAccessToken + StrUtil.COLON + newRefreshToken).getBytes(StandardCharsets.UTF_8),
				Integer.toString(refreshExpiresIn).getBytes(StandardCharsets.UTF_8),
				Integer.toString(accessExpiresIn).getBytes(StandardCharsets.UTF_8), identity);
		if (!Objects.equals(consumed, 1L)) {
			throw ApiV1Exception.rejected("A00009");
		}
		TokenInfoBO tokenInfoBO = new TokenInfoBO();
		tokenInfoBO.setUserInfoInToken(userInfoInTokenBO);
		tokenInfoBO.setSysType(userInfoInTokenBO.getSysType());
		tokenInfoBO.setExpiresIn(accessExpiresIn);
		tokenInfoBO.setRefreshExpiresIn(refreshExpiresIn);
		tokenInfoBO.setAccessToken(encryptToken(newAccessToken, userInfoInTokenBO.getSysType()));
		tokenInfoBO.setRefreshToken(encryptToken(newRefreshToken, userInfoInTokenBO.getSysType()));

		return ServerResponseEntity.success(tokenInfoBO);
	}

	/**
	 * 删除全部的token
	 */
    public long activeSessions(UserInfoInTokenBO identity) {
        Set<String> members=stringRedisTemplate.opsForSet().members(getUidToAccessKey(getApprovalKey(identity)));
        if(members==null) return 0;
        return members.stream().filter(value->{String[] pair=value.split(":",2);return pair.length==2 && Boolean.TRUE.equals(stringRedisTemplate.hasKey(getRefreshIdentityKey(pair[1])));}).count();
    }

	public void deleteAllToken(String appId, Long uid) {
		String uidKey = getUidToAccessKey(getApprovalKey(appId, uid));
		stringRedisTemplate.execute(REVOKE_ALL_TOKENS, List.of(uidKey),
				CacheNames.ACCESS, CacheNames.ACCESS + ":expires:", CacheNames.REFRESH_TO_ACCESS,
				CacheNames.REFRESH_TO_ACCESS + ":expires:", CacheNames.REFRESH_TO_ACCESS + "identity:");
	}

	private static String getApprovalKey(UserInfoInTokenBO userInfoInToken) {
		return getApprovalKey(userInfoInToken.getSysType().toString(), userInfoInToken.getUid());
	}

	private static String getApprovalKey(String appId, Long uid) {
		return uid == null?  appId : appId + StrUtil.COLON + uid;
	}

	private String encryptToken(String token, Integer sysType) {
		return Base64.encode(token + System.currentTimeMillis() + sysType);
	}

	private ServerResponseEntity<TokenPayload> decryptToken(String data) {
		String decryptStr;
		String decodedToken;
		int sysType;
		try {
			decryptStr = Base64.decodeStr(data);
			if (decryptStr.length() < 46) {
				return ServerResponseEntity.showFailMsg("token 格式有误");
			}
			decodedToken = decryptStr.substring(0,32);
			long createTokenTime = Long.parseLong(decryptStr.substring(32,45));
			sysType = Integer.parseInt(decryptStr.substring(45));
			long expiresIn = getMaximumEnvelopeAgeSeconds() * 1000L;
			if (createTokenTime > System.currentTimeMillis() + 60_000L
					|| System.currentTimeMillis() - createTokenTime > expiresIn) {
				return ServerResponseEntity.showFailMsg("token 格式有误");
			}
		}
		catch (Exception e) {
			logger.warn("Rejected malformed or expired token");
			return ServerResponseEntity.showFailMsg("token 格式有误");
		}

		// 防止解密后的token是脚本，从而对redis进行攻击，uuid只能是数字和小写字母
		if (!PrincipalUtil.isSimpleChar(decodedToken)) {
			return ServerResponseEntity.showFailMsg("token 格式有误");
		}
		return ServerResponseEntity.success(new TokenPayload(decodedToken, sysType));
	}

	public String getAccessKey(String accessToken) {
		return CacheNames.ACCESS + accessToken;
	}

	private String getAccessExpiryKey(String accessToken) {
		return CacheNames.ACCESS + ":expires:" + accessToken;
	}

	public String getUidToAccessKey(String approvalKey) {
		return CacheNames.UID_TO_ACCESS + approvalKey;
	}

	public String getRefreshToAccessKey(String refreshToken) {
		return CacheNames.REFRESH_TO_ACCESS + refreshToken;
	}

	private String getRefreshExpiryKey(String refreshToken) {
		return CacheNames.REFRESH_TO_ACCESS + ":expires:" + refreshToken;
	}

	private String getRefreshIdentityKey(String refreshToken) {
		return CacheNames.REFRESH_TO_ACCESS + "identity:" + refreshToken;
	}

	public TokenInfoVO storeAndGetVo(UserInfoInTokenBO userInfoInToken) {
		TokenInfoBO tokenInfoBO = storeAccessToken(userInfoInToken);

		TokenInfoVO tokenInfoVO = new TokenInfoVO();
		tokenInfoVO.setAccessToken(tokenInfoBO.getAccessToken());
		tokenInfoVO.setRefreshToken(tokenInfoBO.getRefreshToken());
		tokenInfoVO.setExpiresIn(tokenInfoBO.getExpiresIn());
		tokenInfoVO.setRefreshExpiresIn(tokenInfoBO.getRefreshExpiresIn());
		tokenInfoVO.setSysType(userInfoInToken.getSysType());
		return tokenInfoVO;
	}

	public void updateUserInfoByUidAndAppId(Long uid, String appId, UserInfoInTokenBO userInfoInTokenBO) {
		if (userInfoInTokenBO == null) {
			return;
		}
		String uidKey = getUidToAccessKey(getApprovalKey(appId, uid));
		Set<String> tokenInfoBoList = stringRedisTemplate.opsForSet().members(uidKey);
		if (tokenInfoBoList == null || tokenInfoBoList.size() == 0) {
			throw new Mall4cloudException(ResponseEnum.UNAUTHORIZED);
		}
		for (String accessTokenWithRefreshToken : tokenInfoBoList) {
			String[] accessTokenWithRefreshTokenArr = accessTokenWithRefreshToken.split(StrUtil.COLON);
			String accessKey = this.getAccessKey(accessTokenWithRefreshTokenArr[0]);
			String refreshIdentityKey = getRefreshIdentityKey(accessTokenWithRefreshTokenArr[1]);
			for (String identityKey : List.of(accessKey, refreshIdentityKey)) {
				UserInfoInTokenBO oldIdentity = (UserInfoInTokenBO) redisTemplate.opsForValue().get(identityKey);
				Long remaining = redisTemplate.getExpire(identityKey, TimeUnit.SECONDS);
				if (oldIdentity != null && remaining != null && remaining > 0) {
					BeanUtils.copyProperties(userInfoInTokenBO, oldIdentity, "loginChannel", "loginTimeMillis");
					redisTemplate.opsForValue().setIfPresent(identityKey, oldIdentity, remaining, TimeUnit.SECONDS);
				}
			}
		}
	}

	private static final class TokenPayload {
		private final String token;
		private final Integer sysType;

		private TokenPayload(String token, Integer sysType) {
			this.token = token;
			this.sysType = sysType;
		}
	}

	private boolean isSupportedSysType(Integer sysType) {
		return Objects.equals(sysType, SysTypeEnum.ORDINARY.value())
				|| Objects.equals(sysType, SysTypeEnum.MULTISHOP.value())
				|| Objects.equals(sysType, SysTypeEnum.PLATFORM.value());
	}
}
