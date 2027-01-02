package com.mall4j.cloud.user.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.auth.dto.SmsCodeConsumeDTO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.auth.vo.AuthAccountVO;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.platform.feign.ConfigFeignClient;
import com.mall4j.cloud.api.user.vo.UserApiVO;
import com.mall4j.cloud.common.cache.constant.UserCacheNames;
import com.mall4j.cloud.common.database.dto.PageDTO;
import com.mall4j.cloud.common.database.util.PageUtil;
import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.util.ConsumerWebClient;
import com.mall4j.cloud.user.dto.UserRegisterDTO;
import com.mall4j.cloud.user.model.User;
import com.mall4j.cloud.user.mapper.UserMapper;
import com.mall4j.cloud.user.service.UserService;
import io.seata.spring.annotation.GlobalTransactional;
import com.mall4j.cloud.common.util.BeanUtil;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 用户表
 *
 * @author YXF
 * @date 2020-12-08 11:18:04
 */
@Service
public class UserServiceImpl implements UserService {
    @Autowired private com.mall4j.cloud.user.service.MemberService members;

    @Autowired
    private UserMapper userMapper;
    @Autowired
    private AccountFeignClient accountFeignClient;

    @Autowired
    private SegmentFeignClient segmentFeignClient;

    @Autowired
    private ConfigFeignClient configFeignClient;

    @Override
    public PageVO<UserApiVO> page(PageDTO pageDTO) {
        return PageUtil.doPage(pageDTO, () -> userMapper.list());
    }

    @Override
    @Cacheable(cacheNames = UserCacheNames.USER_INFO, key = "#userId")
    public UserApiVO getByUserId(Long userId) {
        return userMapper.getByUserId(userId);
    }

    @Override
    @CacheEvict(cacheNames = UserCacheNames.USER_INFO, key = "#user.userId")
    public void update(User user) {
        userMapper.update(user);
    }

    @Override
    public List<UserApiVO> getUserByUserIds(List<Long> userIds) {
        if (CollUtil.isEmpty(userIds)) {
            return new ArrayList<>();
        }
        return userMapper.getUserByUserIds(userIds);
    }

    @Override
    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public Long save(UserRegisterDTO param, ConsumerWebClient client) {
        String registrationIp = client.peerIp();
        this.checkRegisterInfo(param);

        String publishedTermsVersion = getPublishedTermsVersion();
        if (!publishedTermsVersion.equals(param.getAgreementVersion())) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "agreementVersion", "请阅读并同意当前生效的用户协议");
        }

        ServerResponseEntity<Long> segmentIdResponse = segmentFeignClient.getSegmentId(User.DISTRIBUTED_ID_KEY);
        if (!segmentIdResponse.isSuccess()) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        Long userId = segmentIdResponse.getData();
        if (userId == null || userId <= 0) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");

        SmsCodeConsumeDTO sms = new SmsCodeConsumeDTO();
        sms.setPhone(param.getUserName());
        sms.setScene("REGISTER");
        sms.setRequestId(param.getSmsRequestId());
        sms.setCode(param.getSmsCode());
        ServerResponseEntity<Void> smsResponse = accountFeignClient.consumeSmsCode(sms);
        if (smsResponse == null || !smsResponse.isSuccess()) {
            String errorCode = smsResponse == null ? null : smsResponse.getCode();
            if ("SMS_CODE_EXPIRED".equals(errorCode) || "SMS_CODE_INVALID".equals(errorCode)) {
                throw ApiV1Exception.rejected(errorCode);
            }
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }

        AuthAccountDTO authAccountDTO = new AuthAccountDTO();
        authAccountDTO.setCreateIp(registrationIp != null && registrationIp.length() <= 15 ? registrationIp : "");
        authAccountDTO.setPassword(param.getPassword());
        authAccountDTO.setIsAdmin(0);
        authAccountDTO.setSysType(SysTypeEnum.ORDINARY.value());
        authAccountDTO.setUsername(param.getUserName());
        authAccountDTO.setStatus(1);
        authAccountDTO.setUserId(userId);

        // 保存统一账户信息
        ServerResponseEntity<Long> serverResponse = accountFeignClient.save(authAccountDTO);
        // 抛异常回滚
        if (serverResponse == null || !serverResponse.isSuccess()) {
            if (serverResponse != null && "PHONE_ALREADY_REGISTERED".equals(serverResponse.getCode())) throw ApiV1Exception.rejected("PHONE_ALREADY_REGISTERED");
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }

        User user = new User();
        user.setUserId(userId);
        user.setNickName(param.getNickName() == null || param.getNickName().isBlank() ? param.getUserName() : param.getNickName());
        user.setStatus(1);
        // 这里保存之后才有用户id
        userMapper.save(user);
        userMapper.insertRegistrationChannel(userId, client.channel());
        members.initialize(userId);
        userMapper.insertRegistrationConsent(userId, "TERMS", publishedTermsVersion, safeIp(registrationIp));

        if (serverResponse.getData() == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return serverResponse.getData();
    }

    private String getPublishedTermsVersion() {
        try {
            ServerResponseEntity<String> response = configFeignClient.getConfig("site.agreementVersion");
            String version = response == null ? null : response.getData();
            if (response == null || !response.isSuccess() || version == null || version.isBlank() || version.length() > 32) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            return version;
        }
        catch (ApiV1Exception exception) { throw exception; }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private String safeIp(String ip) {
        if (ip == null || ip.isBlank()) return "";
        return ip.length() <= 45 ? ip : "";
    }

    private void checkRegisterInfo(UserRegisterDTO userRegisterDTO) {
        ServerResponseEntity<AuthAccountVO> responseEntity = accountFeignClient.getByUsernameAndSysType(userRegisterDTO.getUserName(), SysTypeEnum.ORDINARY);
        if (responseEntity == null || !responseEntity.isSuccess()) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if (Objects.nonNull(responseEntity.getData())) {
            throw ApiV1Exception.rejected("PHONE_ALREADY_REGISTERED");
        }
    }

}
