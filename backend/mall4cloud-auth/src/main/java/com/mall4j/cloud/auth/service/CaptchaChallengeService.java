package com.mall4j.cloud.auth.service;

import com.anji.captcha.model.common.ResponseModel;
import com.anji.captcha.model.vo.CaptchaVO;
import com.anji.captcha.service.CaptchaService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.auth.dto.CaptchaChallenge;
import com.mall4j.cloud.auth.dto.CaptchaChallengeRequest;
import com.mall4j.cloud.auth.dto.CaptchaCheckRequest;
import com.mall4j.cloud.auth.dto.CaptchaProof;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.net.URI;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class CaptchaChallengeService {
    private static final long CHALLENGE_TTL_SECONDS = 120;
    private static final long PROOF_TTL_SECONDS = 180;
    private final CaptchaService captchaService;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final String publicBaseUrl;

    public CaptchaChallengeService(CaptchaService captchaService, StringRedisTemplate redis, ObjectMapper mapper,
                                   @Value("${morrow.auth.captcha.public-base-url:}") String publicBaseUrl) {
        this.captchaService = captchaService;
        this.redis = redis;
        this.mapper = mapper;
        this.publicBaseUrl = publicBaseUrl.replaceAll("/+$", "");
    }

    public CaptchaChallenge create(CaptchaChallengeRequest request) {
        if (request == null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "请求体不能为空");
        rejectUnknown(request);
        if (!"blockPuzzle".equals(request.getCaptchaType())) field("captchaType", "只支持blockPuzzle");
        if (request.getClientNonce() == null || !request.getClientNonce().matches("^[A-Za-z0-9_-]{1,80}$")) {
            field("clientNonce", "clientNonce格式不正确");
        }
        if (publicBaseUrl.isBlank() || publicBaseUrl.length() > 1800 || !isValidPublicBaseUrl(publicBaseUrl)) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        CaptchaVO anjiRequest = new CaptchaVO();
        anjiRequest.setCaptchaType("blockPuzzle");
        anjiRequest.setClientUid("morrow-" + request.getClientNonce());
        ResponseModel response;
        try {
            response = captchaService.get(anjiRequest);
        }
        catch (RuntimeException exception) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        JsonNode data = repData(response);
        String anjiToken = text(data, "token");
        String secretKey = text(data, "secretKey");
        String backgroundValue = text(data, "originalImageBase64");
        String pieceValue = text(data, "jigsawImageBase64");
        if (!response.isSuccess() || anjiToken == null || secretKey == null || backgroundValue == null || pieceValue == null) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        StoredImage background = parseImage(backgroundValue);
        StoredImage piece = parseImage(pieceValue);

        String externalToken = UUID.randomUUID().toString().replace("-", "");
        Map<String, String> record = Map.of("anjiToken", anjiToken, "secretKey", secretKey,
                "background", background.base64(), "backgroundType", background.mediaType(),
                "piece", piece.base64(), "pieceType", piece.mediaType());
        try {
            redis.opsForValue().set(challengeKey(externalToken), mapper.writeValueAsString(record),
                    CHALLENGE_TTL_SECONDS, TimeUnit.SECONDS);
        }
        catch (Exception exception) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        String imagePath = "/mall4cloud_auth/ua/captcha/image/" + externalToken + "/";
        String expiresAt = Instant.now().plusSeconds(CHALLENGE_TTL_SECONDS).toString();
        return new CaptchaChallenge(externalToken, publicBaseUrl + imagePath + "background",
                publicBaseUrl + imagePath + "piece", expiresAt);
    }

    public CaptchaProof check(CaptchaCheckRequest request) {
        if (request == null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "请求体不能为空");
        rejectUnknown(request);
        if (request.getCaptchaToken() == null || !request.getCaptchaToken().matches("^[A-Za-z0-9_-]{1,80}$")) {
            field("captchaToken", "captchaToken格式不正确");
        }
        if (request.getEncryptedPoint() == null || request.getEncryptedPoint().isBlank()
                || request.getEncryptedPoint().length() > 4096) field("encryptedPoint", "encryptedPoint格式不正确");
        String rawPoint;
        try {
            rawPoint = CaptchaPointCodec.decrypt(request.getCaptchaToken(), request.getEncryptedPoint(), mapper);
        }
        catch (IllegalArgumentException exception) {
            throw ApiV1Exception.rejected("CAPTCHA_INVALID");
        }
        JsonNode record = readChallenge(request.getCaptchaToken());
        String secretKey = text(record, "secretKey");
        String anjiToken = text(record, "anjiToken");
        if (secretKey == null || anjiToken == null) throw ApiV1Exception.rejected("CAPTCHA_INVALID");

        CaptchaVO anjiCheck = new CaptchaVO();
        anjiCheck.setCaptchaType("blockPuzzle");
        anjiCheck.setToken(anjiToken);
        anjiCheck.setPointJson(CaptchaPointCodec.encryptForAnji(rawPoint, secretKey));
        ResponseModel response;
        try {
            response = captchaService.check(anjiCheck);
        }
        catch (RuntimeException exception) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        JsonNode repData = repData(response);
        if (!response.isSuccess() || !repData.path("result").asBoolean(false)) {
            throw ApiV1Exception.rejected("CAPTCHA_INVALID");
        }
        Boolean firstCheck;
        try {
            firstCheck = redis.opsForValue().setIfAbsent(checkedKey(request.getCaptchaToken()), "1",
                    CHALLENGE_TTL_SECONDS, TimeUnit.SECONDS);
        }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (firstCheck == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!Boolean.TRUE.equals(firstCheck)) throw ApiV1Exception.rejected("CAPTCHA_INVALID");

        String proof = CaptchaPointCodec.encryptForAnji(anjiToken + "---" + rawPoint, secretKey);
        return new CaptchaProof(proof, Instant.now().plusSeconds(PROOF_TTL_SECONDS).toString());
    }

    public ImageResource image(String captchaToken, String imageKind) {
        if (captchaToken == null || !captchaToken.matches("^[A-Za-z0-9_-]{1,80}$")) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
        if (!"background".equals(imageKind) && !"piece".equals(imageKind)) throw ApiV1Exception.rejected("NOT_FOUND");
        JsonNode record = readChallenge(captchaToken);
        String encoded = text(record, imageKind);
        if (encoded == null) throw ApiV1Exception.rejected("NOT_FOUND");
        try {
            return new ImageResource(Base64.getDecoder().decode(encoded), text(record, imageKind + "Type"));
        }
        catch (IllegalArgumentException exception) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
    }

    private JsonNode readChallenge(String captchaToken) {
        try {
            String json = redis.opsForValue().get(challengeKey(captchaToken));
            if (json == null) throw ApiV1Exception.rejected("CAPTCHA_INVALID");
            return mapper.readTree(json);
        }
        catch (ApiV1Exception exception) { throw exception; }
        catch (Exception exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private JsonNode repData(ResponseModel response) {
        if (response == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        JsonNode root = mapper.valueToTree(response);
        return root.path("repData");
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    private StoredImage parseImage(String value) {
        int comma = value.indexOf(',');
        String payload = value;
        String declaredType = null;
        if (value.startsWith("data:image/") && comma >= 0) {
            String metadata = value.substring(5, comma);
            int separator = metadata.indexOf(';');
            declaredType = separator >= 0 ? metadata.substring(0, separator) : metadata;
            payload = value.substring(comma + 1);
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(payload);
            if (bytes.length < 8 || bytes.length > 1_048_576) throw new IllegalArgumentException();
            String mediaType = sniffImageType(bytes);
            if (mediaType == null) mediaType = declaredType;
            if (!isAllowedImageType(mediaType)) throw new IllegalArgumentException();
            return new StoredImage(Base64.getEncoder().encodeToString(bytes), mediaType);
        }
        catch (IllegalArgumentException exception) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    private String sniffImageType(byte[] bytes) {
        if (bytes.length >= 8 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') return "image/png";
        if (bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff) return "image/jpeg";
        if (bytes.length >= 6 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') return "image/gif";
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') return "image/webp";
        return null;
    }

    private boolean isAllowedImageType(String mediaType) {
        return "image/png".equals(mediaType) || "image/jpeg".equals(mediaType)
                || "image/gif".equals(mediaType) || "image/webp".equals(mediaType);
    }

    private boolean isValidPublicBaseUrl(String value) {
        try {
            URI uri = URI.create(value);
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || !"/api".equals(uri.getPath())) return false;
            if ("https".equalsIgnoreCase(uri.getScheme())) return true;
            if (!"http".equalsIgnoreCase(uri.getScheme())) return false;
            String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
            return "localhost".equals(host) || "::1".equals(host) || "[::1]".equals(host)
                    || "127.0.0.1".equals(host);
        }
        catch (IllegalArgumentException exception) { return false; }
    }

    private String challengeKey(String token) { return "morrow:auth:captcha:challenge:" + token; }
    private String checkedKey(String token) { return "morrow:auth:captcha:checked:" + token; }

    private void rejectUnknown(CaptchaChallengeRequest request) {
        if (!request.getUnknownFields().isEmpty()) field(request.getUnknownFields().get(0), "请求包含未定义字段");
    }
    private void rejectUnknown(CaptchaCheckRequest request) {
        if (!request.getUnknownFields().isEmpty()) field(request.getUnknownFields().get(0), "请求包含未定义字段");
    }
    private void field(String name, String message) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", name, message); }

    private record StoredImage(String base64, String mediaType) { }
    public record ImageResource(byte[] bytes, String mediaType) { }
}
