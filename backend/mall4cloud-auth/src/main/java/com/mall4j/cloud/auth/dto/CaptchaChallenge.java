package com.mall4j.cloud.auth.dto;

public record CaptchaChallenge(String captchaToken, String backgroundUrl, String pieceUrl, String expiresAt) { }
