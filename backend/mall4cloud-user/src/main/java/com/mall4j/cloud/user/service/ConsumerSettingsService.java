package com.mall4j.cloud.user.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.cache.constant.UserCacheNames;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.user.model.User;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
public class ConsumerSettingsService {
    @org.springframework.beans.factory.annotation.Autowired private MemberService members;
    private static final Set<String> PROFILE_FIELDS = Set.of("nickname", "gender", "birthday", "email", "avatarFileId", "version");
    private static final Set<String> PREFERENCE_FIELDS = Set.of("siteMessages", "smsExpiryReminder", "wechatExpiryReminder", "version");
    private static final Set<String> GENDERS = Set.of("UNDISCLOSED", "MALE", "FEMALE");
    private final JdbcTemplate jdbc;
    private final UserService users;
    private final AccountFeignClient accounts;
    private final FileReferenceFeignClient files;
    private final CacheManager caches;

    public ConsumerSettingsService(JdbcTemplate jdbc, UserService users, AccountFeignClient accounts,
                                   FileReferenceFeignClient files, CacheManager caches) {
        this.jdbc = jdbc;
        this.users = users;
        this.accounts = accounts;
        this.files = files;
        this.caches = caches;
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Profile(String userId, String nickname, String phone, String gender, LocalDate birthday,
                          String email, String avatarUrl, String memberLevel, int version) { }

    public record Preferences(boolean siteMessages, boolean smsExpiryReminder, boolean wechatExpiryReminder,
                              int version) { }

    private record ProfileRow(String nickname, String avatarUrl, Long avatarFileId, String gender,
                              LocalDate birthday, String email, int version) { }

    public Profile profile() {
        long userId = consumerId();
        return profile(userId, row(userId), phone(userId));
    }

    @GlobalTransactional(rollbackFor = Exception.class)
    @Transactional(rollbackFor = Exception.class)
    public Profile saveProfile(JsonNode input) {
        long userId = consumerId();
        fields(input, PROFILE_FIELDS);
        int expected = version(input);
        String nickname = text(input, "nickname", 1, 20);
        String gender = text(input, "gender", 1, 16);
        if (!GENDERS.contains(gender)) throw field("gender", "性别选项无效");
        String email = text(input, "email", 0, 254);
        if (!email.isEmpty() && !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) throw field("email", "邮箱格式不正确");
        LocalDate birthday = birthday(input.get("birthday"));
        lockActiveUser(userId);
        String phone = phone(userId);

        // Serialize first creation on the existing user row. A PK self-update in an UPSERT is
        // unsupported by Seata's INSERT ON DUPLICATE executor and is unnecessary with this lock.
        if (jdbc.queryForList("SELECT user_id FROM consumer_profile WHERE user_id = ?", Long.class, userId).isEmpty()) {
            jdbc.update("INSERT INTO consumer_profile(user_id) VALUES (?)", userId);
        }
        if (jdbc.update("""
                UPDATE consumer_profile SET gender = ?, birthday = ?, email = ?, version = version + 1
                WHERE user_id = ? AND version = ? AND version < 2147483647
                """, gender, birthday, email, userId, expected) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        ProfileRow current = row(userId);
        User user = new User();
        user.setUserId(userId);
        user.setNickName(nickname);
        if (input.has("avatarFileId")) {
            Long nextId = avatarId(input.get("avatarFileId"));
            String nextUrl = nextId == null ? null : claimAvatar(userId, nextId);
            jdbc.update("UPDATE consumer_profile SET avatar_file_id = ?, avatar_url = ? WHERE user_id = ?",
                    nextId, nextUrl, userId);
            user.setPic(nextUrl == null || nextUrl.length() > 255 ? "" : nextUrl);
            if (current.avatarFileId() != null && !Objects.equals(current.avatarFileId(), nextId)) {
                var response = files.release(avatarReference(userId, current.avatarFileId()));
                if (response == null || (!response.isSuccess() && !"NOT_FOUND".equals(response.getCode()))) {
                    throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                }
            }
        }
        users.update(user);
        // UserService evicts during the write; evict once more after commit so a concurrent read
        // cannot leave the pre-commit nickname/avatar in the shared user cache.
        evictAfterCommit(userId);
        jdbc.update("UPDATE morrow_member_profile SET version=version+1 WHERE user_id=? AND version<2147483647",userId);
        return profile(userId, row(userId), phone);
    }

    public Preferences preferences() {
        long userId = consumerId();
        row(userId);
        return preferences(userId);
    }

    @Transactional
    public Preferences savePreferences(JsonNode input) {
        long userId = consumerId();
        fields(input, PREFERENCE_FIELDS);
        int expected = version(input);
        boolean site = flag(input, "siteMessages");
        boolean sms = flag(input, "smsExpiryReminder");
        boolean wechat = flag(input, "wechatExpiryReminder");
        lockActiveUser(userId);
        if (jdbc.queryForList("SELECT user_id FROM consumer_notification_preference WHERE user_id = ?", Long.class, userId).isEmpty()) {
            jdbc.update("INSERT INTO consumer_notification_preference(user_id) VALUES (?)", userId);
        }
        if (jdbc.update("""
                UPDATE consumer_notification_preference
                SET site_messages = ?, sms_expiry_reminder = ?, wechat_expiry_reminder = ?, version = version + 1
                WHERE user_id = ? AND version = ? AND version < 2147483647
                """, site, sms, wechat, userId, expected) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        return new Preferences(site, sms, wechat, expected + 1);
    }

    private Preferences preferences(long userId) {
        return jdbc.query("""
                SELECT site_messages, sms_expiry_reminder, wechat_expiry_reminder, version
                FROM consumer_notification_preference WHERE user_id = ?
                """, (rs, n) -> new Preferences(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3), rs.getInt(4)),
                userId).stream().findFirst().orElse(new Preferences(true, false, false, 1));
    }

    private void lockActiveUser(long userId) {
        // Both settings writers take the same stable ownership lock before looking for an optional
        // projection row. Disabled/deleted users cannot initialize settings or win a later CAS.
        if (jdbc.queryForList("SELECT user_id FROM `user` WHERE user_id = ? AND status = 1 FOR UPDATE", Long.class, userId).isEmpty()) {
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
    }

    private ProfileRow row(long userId) {
        return jdbc.query("""
                SELECT u.nick_name, COALESCE(p.avatar_url, NULLIF(u.pic, '')) AS avatar_url, p.avatar_file_id,
                       COALESCE(p.gender, 'UNDISCLOSED') AS gender, p.birthday, COALESCE(p.email, '') AS email,
                       COALESCE(p.version, 1) AS version
                FROM `user` u LEFT JOIN consumer_profile p ON p.user_id = u.user_id
                WHERE u.user_id = ? AND u.status = 1
                """, (rs, n) -> new ProfileRow(rs.getString("nick_name"), rs.getString("avatar_url"),
                rs.getObject("avatar_file_id", Long.class), rs.getString("gender"),
                rs.getObject("birthday", LocalDate.class), rs.getString("email"), rs.getInt("version")), userId)
                .stream().findFirst().orElseThrow(() -> ApiV1Exception.rejected("NOT_FOUND"));
    }

    private Profile profile(long userId, ProfileRow row, String phone) {
        String nickname = row.nickname() == null || row.nickname().isBlank() ? "商城用户" : row.nickname();
        return new Profile(Long.toString(userId), nickname, phone, row.gender(), row.birthday(), row.email(),
                row.avatarUrl(), members.identity(userId).memberLevel(), row.version());
    }

    private String phone(long userId) {
        var result = accounts.getByUserIdAndSysType(userId, SysTypeEnum.ORDINARY.value(), null);
        if (result == null || !result.isSuccess() || result.getData() == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        String username = result.getData().getUsername();
        if (username == null || !username.matches("^1[3-9][0-9]{9}$")) throw ApiV1Exception.rejected("NOT_FOUND");
        return username;
    }

    private String claimAvatar(long userId, long fileId) {
        var result = files.claim(avatarReference(userId, fileId));
        if (result != null && result.isSuccess() && result.getData() != null) {
            for (var file : result.getData()) {
                if (Objects.equals(file.getFileId(), fileId) && "AVATAR".equals(file.getScene())
                        && "READY".equals(file.getStatus()) && file.getUrl() != null && !file.getUrl().isBlank()) {
                    return file.getUrl();
                }
            }
        }
        throw ApiV1Exception.rejected("FILE_NOT_READY");
    }

    private FileReferenceRequest avatarReference(long userId, long fileId) {
        var request = new FileReferenceRequest();
        request.setFileIds(List.of(fileId));
        request.setScene("AVATAR");
        request.setReferenceType("USER_AVATAR");
        request.setReferenceId(Long.toString(userId));
        request.setOwnerSysType(SysTypeEnum.ORDINARY.value());
        request.setOwnerUserId(userId);
        return request;
    }

    private long consumerId() {
        var identity = AuthUserContext.get();
        if (identity == null || identity.getUserId() == null || identity.getUserId() <= 0
                || !Objects.equals(identity.getSysType(), SysTypeEnum.ORDINARY.value())) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        return identity.getUserId();
    }

    private void evictAfterCommit(long userId) {
        Runnable evict = () -> {
            var cache = caches.getCache(UserCacheNames.USER_INFO);
            if (cache != null) cache.evict(userId);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { evict.run(); }
            });
        } else {
            evict.run();
        }
    }

    private void fields(JsonNode input, Set<String> allowed) {
        if (input == null || !input.isObject()) throw field("body", "请求体必须为对象");
        var names = input.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            if (!allowed.contains(name)) throw field(name, "该字段不能修改");
        }
    }

    private String text(JsonNode input, String name, int min, int max) {
        JsonNode field = input.path(name);
        if (!field.isTextual()) throw field(name, "必须为文本");
        String value = field.asText().strip();
        if (value.length() < min || value.length() > max) throw field(name, "文本长度不符合要求");
        return value;
    }

    private int version(JsonNode input) {
        JsonNode node = input.path("version");
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.asInt() < 1) {
            throw field("version", "版本必须为正整数");
        }
        return node.asInt();
    }

    private boolean flag(JsonNode input, String name) {
        if (!input.path(name).isBoolean()) throw field(name, "必须为布尔值");
        return input.path(name).asBoolean();
    }

    private LocalDate birthday(JsonNode value) {
        if (value == null || value.isNull()) return null;
        if (value.isTextual()) {
            try {
                LocalDate date = LocalDate.parse(value.asText());
                if (value.asText().length() == 10 && !date.isAfter(LocalDate.now())) return date;
            } catch (DateTimeParseException ignored) { }
        }
        throw field("birthday", "请输入有效生日");
    }

    private Long avatarId(JsonNode value) {
        if (value.isNull()) return null;
        if (value.isTextual() && value.asText().matches("^[1-9][0-9]{0,18}$")) {
            try { return Long.parseLong(value.asText()); }
            catch (NumberFormatException ignored) { }
        }
        throw field("avatarFileId", "图片编号无效");
    }

    private ApiV1Exception field(String name, String message) {
        return ApiV1Exception.fieldError("VALIDATION_FAILED", name, message);
    }
}
