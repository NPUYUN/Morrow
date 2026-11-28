package com.mall4j.cloud.auth.service.impl;

import cn.hutool.core.util.StrUtil;
import com.mall4j.cloud.auth.constant.AuthAccountStatusEnum;
import com.mall4j.cloud.auth.model.AuthAccount;
import com.mall4j.cloud.common.security.bo.AuthAccountInVerifyBO;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.security.constant.InputUserNameEnum;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.auth.service.AuthAccountService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.util.PrincipalUtil;
import jakarta.annotation.Resource;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * @author FrozenWatermelon
 * @date 2020/7/2
 */
@Service
public class AuthAccountServiceImpl implements AuthAccountService {

	@Resource
	private AuthAccountMapper authAccountMapper;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private StringRedisTemplate stringRedisTemplate;

	private static final long CONSUMER_FAILURE_WINDOW_SECONDS = 10 * 60;
	private static final long CONSUMER_LOCK_SECONDS = 15 * 60;
	private static final DefaultRedisScript<Long> INCREMENT_WITH_TTL = new DefaultRedisScript<>(
			"local value = redis.call('INCR', KEYS[1]); if value == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]); end; return value",
			Long.class);


	public static final String USER_NOT_FOUND_SECRET = "USER_NOT_FOUND_SECRET";

	private static String userNotFoundEncodedPassword;

	@Override
	public ServerResponseEntity<UserInfoInTokenBO> getUserInfoInTokenByInputUserNameAndPassword(String inputUserName,
			String password, Integer sysType, String clientIp) {

		if (StrUtil.isBlank(inputUserName)) {
			return ServerResponseEntity.showFailMsg("用户名不能为空");
		}
		if (StrUtil.isBlank(password)) {
			return ServerResponseEntity.showFailMsg("密码不能为空");
		}

		if (isRateLimited(inputUserName, sysType, clientIp)) {
			return ServerResponseEntity.showFailMsg("登录请求过于频繁，请稍后再试");
		}

		boolean consumer = Objects.equals(sysType, SysTypeEnum.ORDINARY.value());
		String lockKey = consumer ? protectionKey("auth:login:locked:", sysType, inputUserName) : null;
		if (consumer && Boolean.TRUE.equals(stringRedisTemplate.hasKey(lockKey))) {
			Long remaining = stringRedisTemplate.getExpire(lockKey, TimeUnit.SECONDS);
			long minutes = Math.max(1, (remaining == null ? CONSUMER_LOCK_SECONDS : remaining + 59) / 60);
			return ServerResponseEntity.showFailMsg("密码错误次数过多，账号已临时锁定，请" + minutes + "分钟后再试");
		}

		InputUserNameEnum inputUserNameEnum = null;

		// Consumer accounts store the verified phone number in auth_account.username.
		// Keep legacy username login available to existing uni-app accounts.
		if (consumer && PrincipalUtil.isMobile(inputUserName)) {
			inputUserNameEnum = InputUserNameEnum.PHONE;
		} else if (PrincipalUtil.isUserName(inputUserName)) {
			inputUserNameEnum = InputUserNameEnum.USERNAME;
		}

		if (inputUserNameEnum == null) {
			return ServerResponseEntity.showFailMsg(consumer ? "请输入正确的手机号" : "请输入正确的用户名");
		}

		AuthAccountInVerifyBO authAccountInVerifyBO = authAccountMapper
				.getAuthAccountInVerifyByInputUserName(inputUserNameEnum.value(), inputUserName, sysType);

		if (authAccountInVerifyBO == null) {
			prepareTimingAttackProtection();
			// 再次进行运算，防止计时攻击
			// 计时攻击（Timing
			// attack），通过设备运算的用时来推断出所使用的运算操作，或者通过对比运算的时间推定数据位于哪个存储设备，或者利用通信的时间差进行数据窃取。
			mitigateAgainstTimingAttack(password);
			return ServerResponseEntity.showFailMsg("用户名或密码不正确");
		}

		if (!Objects.equals(authAccountInVerifyBO.getStatus(), AuthAccountStatusEnum.ENABLE.value())) {
			return Objects.equals(authAccountInVerifyBO.getStatus(), AuthAccountStatusEnum.DISABLE.value())
					? ServerResponseEntity.showFailMsg("用户已禁用，请联系客服")
					: ServerResponseEntity.showFailMsg("用户名或密码不正确");
		}

		if (!passwordEncoder.matches(password, authAccountInVerifyBO.getPassword())) {
			if (consumer) {
				Long failures = incrementWithExpiry(protectionKey("auth:login:fail:", sysType, inputUserName),
						CONSUMER_FAILURE_WINDOW_SECONDS);
				if (failures != null && failures >= 5) {
					stringRedisTemplate.opsForValue().set(lockKey, "1", CONSUMER_LOCK_SECONDS, TimeUnit.SECONDS);
					stringRedisTemplate.delete(protectionKey("auth:login:fail:", sysType, inputUserName));
					return ServerResponseEntity.showFailMsg("密码错误次数过多，账号已临时锁定，请15分钟后再试");
				}
			}
			return ServerResponseEntity.showFailMsg("用户名或密码不正确");
		}

		if (consumer) {
			stringRedisTemplate.delete(protectionKey("auth:login:fail:", sysType, inputUserName));
		}

		return ServerResponseEntity.success(BeanUtil.map(authAccountInVerifyBO, UserInfoInTokenBO.class));
	}

	private boolean isRateLimited(String principal, Integer sysType, String clientIp) {
		Long ipAttempts = incrementWithExpiry("auth:login:rate:ip:" + hash(clientIp == null ? "unknown" : clientIp), 60);
		Long principalAttempts = incrementWithExpiry("auth:login:rate:principal:" + sysType + ":" + hash(principal), 600);
		return (ipAttempts != null && ipAttempts > 60) || (principalAttempts != null && principalAttempts > 20);
	}

	private Long incrementWithExpiry(String key, long ttlSeconds) {
		return stringRedisTemplate.execute(INCREMENT_WITH_TTL, Collections.singletonList(key), String.valueOf(ttlSeconds));
	}

	private String protectionKey(String prefix, Integer sysType, String principal) {
		return prefix + sysType + ":" + hash(principal);
	}

	private String hash(String value) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(String.valueOf(value).getBytes(StandardCharsets.UTF_8));
			StringBuilder hex = new StringBuilder(digest.length * 2);
			for (byte item : digest) {
				hex.append(String.format("%02x", item));
			}
			return hex.toString();
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is unavailable", exception);
		}
	}

	/** Clear stale lockout state when an account identifier or password is changed. */
	@Override
	public void clearLoginProtection(String principal, Integer sysType) {
		if (principal == null || sysType == null) {
			return;
		}
		stringRedisTemplate.delete(protectionKey("auth:login:locked:", sysType, principal));
		stringRedisTemplate.delete(protectionKey("auth:login:fail:", sysType, principal));
	}

    @Override
    public AuthAccount getByUserIdAndType(Long userId, Integer sysType) {
        return authAccountMapper.getByUserIdAndType(userId, sysType);
    }

	@Override
	public void updatePassword(Long userId, Integer sysType, String newPassWord) {
		authAccountMapper.updatePassword(userId, sysType, passwordEncoder.encode(newPassWord));
	}

	@Override
	public AuthAccount getByUid(Long uid) {
		return authAccountMapper.getByUid(uid);
	}

    @Override
    public AuthAccount getAccountByInputUserName(String mobile, Integer systemType) {
        return authAccountMapper.getAccountByInputUserName(mobile,systemType);
    }

    /**
	 * 防止计时攻击
	 */
	private void prepareTimingAttackProtection() {
		if (userNotFoundEncodedPassword == null) {
			userNotFoundEncodedPassword = this.passwordEncoder.encode(USER_NOT_FOUND_SECRET);
		}
	}

	/**
	 * 防止计时攻击
	 */
	private void mitigateAgainstTimingAttack(String presentedPassword) {
		if (presentedPassword != null) {
			this.passwordEncoder.matches(presentedPassword, userNotFoundEncodedPassword);
		}
	}

}
