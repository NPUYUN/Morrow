package com.mall4j.cloud.user.controller.app;


import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.util.ConsumerWebClient;
import jakarta.servlet.http.HttpServletRequest;
import com.mall4j.cloud.user.dto.UserRegisterDTO;
import com.mall4j.cloud.user.service.UserService;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


/**
 * 用户信息
 * @author FrozenWatermelon
 */
@RestController
@RequestMapping("/ua/user/register")
@Tag(name = "app-用户注册接口")
public class UserRegisterController {

    @Autowired
    private  UserService userService;
    @Operation(summary = "注册")
    @PostMapping
    public ServerResponseEntity<Void> register(@RequestBody UserRegisterDTO param, HttpServletRequest request) {
        validate(param);
        userService.save(param, ConsumerWebClient.from(request));
        // Registration deliberately does not create an access token or implicit browser session.
        return ServerResponseEntity.success();
    }

    private void validate(UserRegisterDTO request) {
        if (!request.getUnknownFields().isEmpty()) field(request.getUnknownFields().get(0), "请求包含未定义字段");
        if (request.getUserName() == null || !request.getUserName().matches("^1[3-9][0-9]{9}$")) field("userName", "手机号格式不正确");
        if (request.getPassword() == null || request.getPassword().length() < 6 || request.getPassword().length() > 20) field("password", "消费者密码须为6至20位");
        if (request.getSmsRequestId() == null || !request.getSmsRequestId().matches("^[A-Za-z0-9_-]{1,80}$")) field("smsRequestId", "短信请求编号格式不正确");
        if (request.getSmsCode() == null || !request.getSmsCode().matches("^[0-9]{6}$")) field("smsCode", "短信验证码须为6位数字");
        if (request.getAgreementVersion() == null || request.getAgreementVersion().isBlank() || request.getAgreementVersion().length() > 32) field("agreementVersion", "agreementVersion格式不正确");
        if (request.getNickName() != null && (request.getNickName().isBlank() || request.getNickName().length() > 20)) field("nickName", "昵称长度须为1至20位");
        String passwordError = com.mall4j.cloud.user.service.ConsumerRegistrationPolicy.validatePassword(request.getUserName(), request.getPassword());
        if (passwordError != null) field("password", passwordError);
    }

    private void field(String name, String message) {
        throw ApiV1Exception.fieldError("VALIDATION_FAILED", name, message);
    }

}
