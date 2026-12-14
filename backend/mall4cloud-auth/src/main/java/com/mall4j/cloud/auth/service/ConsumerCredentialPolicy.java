package com.mall4j.cloud.auth.service;

import com.mall4j.cloud.common.util.PrincipalUtil;

/** R18 credential rules for consumer accounts; merchant and platform rules stay separate. */
public final class ConsumerCredentialPolicy {
    private ConsumerCredentialPolicy() { }

    public static boolean isPhone(String principal) {
        return PrincipalUtil.isMobile(principal);
    }

    /** Returns a user-safe reason, or null when the password meets the consumer rule. */
    public static String validatePassword(String principal, String password) {
        if (password == null || password.length() < 6 || password.length() > 20) {
            return "消费者密码须为6至20位";
        }
        if (password.equals(principal)) {
            return "密码不能与手机号相同";
        }
        boolean upper = false;
        boolean lower = false;
        boolean digit = false;
        boolean symbol = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            upper |= Character.isUpperCase(c);
            lower |= Character.isLowerCase(c);
            digit |= Character.isDigit(c);
            symbol |= !Character.isLetterOrDigit(c);
        }
        int categories = (upper ? 1 : 0) + (lower ? 1 : 0) + (digit ? 1 : 0) + (symbol ? 1 : 0);
        return categories >= 2 ? null : "消费者密码须包含大写、小写、数字、特殊符号中的至少两类";
    }
}
