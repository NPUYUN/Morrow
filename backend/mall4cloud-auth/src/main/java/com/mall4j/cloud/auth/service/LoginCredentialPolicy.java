package com.mall4j.cloud.auth.service;

import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.util.PrincipalUtil;

import java.util.Objects;
import java.util.regex.Pattern;

/** Validation for the three independent account namespaces used by AUTH-001. */
public final class LoginCredentialPolicy {
    private static final Pattern STAFF_NAME = Pattern.compile("^[A-Za-z0-9_]{4,16}$");
    private static final Pattern MERCHANT_PASSWORD = Pattern.compile("^[A-Za-z0-9_]{4,16}$");

    private LoginCredentialPolicy() { }

    public static boolean supports(Integer sysType) {
        return Objects.equals(sysType, SysTypeEnum.ORDINARY.value())
                || Objects.equals(sysType, SysTypeEnum.MULTISHOP.value())
                || Objects.equals(sysType, SysTypeEnum.PLATFORM.value());
    }

    public static String validatePrincipal(String principal, Integer sysType) {
        if (principal == null || principal.isBlank() || principal.length() > 32) {
            return "principal长度须为1至32位";
        }
        if (Objects.equals(sysType, SysTypeEnum.ORDINARY.value())) {
            return PrincipalUtil.isMobile(principal) ? null : "消费者principal须为11位大陆手机号";
        }
        if (!supports(sysType)) {
            return "sysType仅支持0、1或2";
        }
        return STAFF_NAME.matcher(principal).matches() && !principal.matches("^\\d+$")
                ? null : "员工principal须为4至16位字母、数字或下划线，且不能全为数字";
    }

    public static String validateCredentials(String principal, String credentials, Integer sysType) {
        if (credentials == null || credentials.length() < 4 || credentials.length() > 20) {
            return "credentials长度须为4至20位";
        }
        if (Objects.equals(sysType, SysTypeEnum.ORDINARY.value())) {
            return ConsumerCredentialPolicy.validatePassword(principal, credentials);
        }
        if (Objects.equals(sysType, SysTypeEnum.MULTISHOP.value())) {
            return MERCHANT_PASSWORD.matcher(credentials).matches() && !credentials.matches("^\\d+$")
                    ? null : "商家credentials须为4至16位字母、数字或下划线，且不能全为数字";
        }
        if (Objects.equals(sysType, SysTypeEnum.PLATFORM.value())) {
            return credentials.length() >= 6 && credentials.length() <= 16
                    ? null : "平台credentials长度须为6至16位";
        }
        return "sysType仅支持0、1或2";
    }
}
