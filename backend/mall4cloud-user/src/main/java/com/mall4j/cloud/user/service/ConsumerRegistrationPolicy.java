package com.mall4j.cloud.user.service;

/** Duplicates the public consumer password rule at the registration boundary; auth remains authoritative at save. */
public final class ConsumerRegistrationPolicy {
    private ConsumerRegistrationPolicy() { }

    public static String validatePassword(String phone, String password) {
        if (password == null || password.length() < 6 || password.length() > 20) return "消费者密码须为6至20位";
        if (password.equals(phone)) return "密码不能与手机号相同";
        boolean upper = false, lower = false, digit = false, symbol = false;
        for (int i = 0; i < password.length(); i++) {
            char value = password.charAt(i);
            upper |= Character.isUpperCase(value);
            lower |= Character.isLowerCase(value);
            digit |= Character.isDigit(value);
            symbol |= !Character.isLetterOrDigit(value);
        }
        int categories = (upper ? 1 : 0) + (lower ? 1 : 0) + (digit ? 1 : 0) + (symbol ? 1 : 0);
        return categories >= 2 ? null : "消费者密码须包含大写、小写、数字、特殊符号中的至少两类";
    }
}
