package com.mall4j.cloud.user.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.auth.vo.AuthAccountVO;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.common.cache.constant.UserCacheNames;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.user.model.User;
import org.junit.jupiter.api.*;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConsumerSettingsServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final UserService users = mock(UserService.class);
    private final AccountFeignClient accounts = mock(AccountFeignClient.class);
    private final FileReferenceFeignClient files = mock(FileReferenceFeignClient.class);
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private ConcurrentMapCacheManager caches;
    private ConsumerSettingsService service;

    @BeforeEach void database() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        jdbc = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        caches = new ConcurrentMapCacheManager(UserCacheNames.USER_INFO);
        jdbc.execute("CREATE TABLE user(user_id BIGINT PRIMARY KEY,nick_name VARCHAR(40),pic VARCHAR(255),status INT)");
        jdbc.update("INSERT INTO user VALUES(1,'原昵称','',1),(2,'另一位','',1),(3,'禁用用户','',0)");
        jdbc.execute("CREATE TABLE consumer_profile(user_id BIGINT PRIMARY KEY,gender VARCHAR(16) DEFAULT 'UNDISCLOSED',birthday DATE,email VARCHAR(254) DEFAULT '',avatar_file_id BIGINT,avatar_url VARCHAR(2048),version INT DEFAULT 1)");
        jdbc.execute("CREATE TABLE consumer_notification_preference(user_id BIGINT PRIMARY KEY,site_messages BOOLEAN DEFAULT TRUE,sms_expiry_reminder BOOLEAN DEFAULT FALSE,wechat_expiry_reminder BOOLEAN DEFAULT FALSE,version INT DEFAULT 1)");
        jdbc.execute("CREATE TABLE morrow_member_profile(user_id BIGINT PRIMARY KEY,version INT DEFAULT 1)");
        doAnswer(call -> {
            User user = call.getArgument(0);
            jdbc.update("UPDATE user SET nick_name=? WHERE user_id=?", user.getNickName(), user.getUserId());
            if (user.getPic() != null) jdbc.update("UPDATE user SET pic=? WHERE user_id=?", user.getPic(), user.getUserId());
            return null;
        }).when(users).update(any());
        var account = new AuthAccountVO(); account.setUsername("19900000099");
        when(accounts.getByUserIdAndSysType(anyLong(), eq(0), isNull())).thenReturn(ServerResponseEntity.success(account));
        service = new ConsumerSettingsService(jdbc, users, accounts, files, caches);
        var members = mock(MemberService.class);
        when(members.identity(anyLong())).thenAnswer(call -> new com.mall4j.cloud.api.user.vo.MemberIdentity(
                Long.toString(call.getArgument(0)), "1", "基础会员", true, 1));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "members", members);
        identity(1, 0);
    }
    @AfterEach void clean() { AuthUserContext.clean(); }
    private void identity(long id, int type) {
        var current = new UserInfoInTokenBO(); current.setUserId(id); current.setSysType(type); AuthUserContext.set(current);
    }
    private ObjectNode profile(int version) {
        var value = json.createObjectNode(); value.put("nickname", "新昵称"); value.put("gender", "UNDISCLOSED");
        value.put("email", ""); value.putNull("birthday"); value.put("version", version); return value;
    }
    private ObjectNode preferences(int version) {
        var value = json.createObjectNode(); value.put("siteMessages", false); value.put("smsExpiryReminder", true);
        value.put("wechatExpiryReminder", false); value.put("version", version); return value;
    }
    private String code(Runnable task) { return assertThrows(ApiV1Exception.class, task::run).getCode(); }

    @Test void defaultsAndFirstWritesAreOwnerBoundAndStaleVersionsCannotOverwrite() {
        assertEquals("1", service.profile().userId()); assertEquals(1, service.profile().version());
        assertEquals(new ConsumerSettingsService.Preferences(true, false, false, 1), service.preferences());
        var saved = tx.execute(s -> service.saveProfile(profile(1)));
        assertEquals("新昵称", saved.nickname()); assertEquals(2, saved.version());
        assertEquals("VERSION_CONFLICT", code(() -> tx.execute(s -> service.saveProfile(profile(1)))));
        identity(2, 0); assertEquals("另一位", service.profile().nickname()); assertEquals(1, service.profile().version());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_profile", Integer.class));
    }

    @Test void concurrentFirstPreferenceWritesHaveExactlyOneWinner() throws Exception {
        var start = new CountDownLatch(1); var pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<String>> replies = new ArrayList<>();
            for (int i = 0; i < 2; i++) replies.add(pool.submit(() -> {
                identity(1, 0);
                try { start.await(); tx.execute(s -> service.savePreferences(preferences(1))); return "OK"; }
                catch (ApiV1Exception error) { return error.getCode(); }
                finally { AuthUserContext.clean(); }
            }));
            start.countDown();
            var values = List.of(replies.get(0).get(15, TimeUnit.SECONDS), replies.get(1).get(15, TimeUnit.SECONDS));
            assertEquals(1, Collections.frequency(values, "OK"));
            assertEquals(1, Collections.frequency(values, "VERSION_CONFLICT"));
            assertEquals(new ConsumerSettingsService.Preferences(false, true, false, 2), service.preferences());
        } finally { pool.shutdownNow(); }
    }

    @Test void concurrentFirstProfileWritesHaveExactlyOneWinnerAndOneRow() throws Exception {
        var start = new CountDownLatch(1); var pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<String>> replies = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                int writer = i;
                replies.add(pool.submit(() -> {
                    identity(1, 0);
                    try {
                        start.await();
                        var input = profile(1); input.put("nickname", "并发昵称" + writer);
                        tx.execute(s -> service.saveProfile(input)); return "OK";
                    } catch (ApiV1Exception error) { return error.getCode(); }
                    finally { AuthUserContext.clean(); }
                }));
            }
            start.countDown();
            var values = List.of(replies.get(0).get(15, TimeUnit.SECONDS), replies.get(1).get(15, TimeUnit.SECONDS));
            assertEquals(1, Collections.frequency(values, "OK"));
            assertEquals(1, Collections.frequency(values, "VERSION_CONFLICT"));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_profile WHERE user_id=1", Integer.class));
            assertEquals(2, service.profile().version());
            assertTrue(service.profile().nickname().matches("并发昵称[01]"));
            verify(users, times(1)).update(any());
        } finally { pool.shutdownNow(); }
    }

    @Test void staleFirstCreationRollsBackOptionalRowsAndCanBeRetriedWithTheOriginalVersion() {
        assertEquals("VERSION_CONFLICT", code(() -> tx.execute(s -> service.saveProfile(profile(2)))));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_profile", Integer.class));
        assertEquals("VERSION_CONFLICT", code(() -> tx.execute(s -> service.savePreferences(preferences(2)))));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_notification_preference", Integer.class));
        assertEquals(2, tx.execute(s -> service.saveProfile(profile(1))).version());
        assertEquals(2, tx.execute(s -> service.savePreferences(preferences(1))).version());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_profile", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_notification_preference", Integer.class));
    }

    @Test void malformedTypesAndIdentityFieldsAreRejectedWithoutAnyWrite() {
        for (String name : List.of("userId", "phone", "memberLevel", "avatarUrl")) {
            var value = profile(1); value.put(name, "2");
            assertEquals("VALIDATION_FAILED", code(() -> tx.execute(s -> service.saveProfile(value))));
        }
        var numeric = profile(1); numeric.put("version", "1");
        assertEquals("VALIDATION_FAILED", code(() -> tx.execute(s -> service.saveProfile(numeric))));
        var numericAvatar = profile(1); numericAvatar.put("avatarFileId", 42);
        assertEquals("VALIDATION_FAILED", code(() -> tx.execute(s -> service.saveProfile(numericAvatar))));
        var numericFlag = preferences(1); numericFlag.put("siteMessages", 1);
        assertEquals("VALIDATION_FAILED", code(() -> tx.execute(s -> service.savePreferences(numericFlag))));
        var future = profile(1); future.put("birthday", "2999-01-01");
        assertEquals("VALIDATION_FAILED", code(() -> tx.execute(s -> service.saveProfile(future))));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_profile", Integer.class));
        verifyNoInteractions(files, users);
    }

    @Test void nonConsumersAndInactiveUsersCannotReadOrCreateSettings() {
        identity(1, 1); assertEquals("FORBIDDEN", code(() -> service.profile()));
        identity(1, 2); assertEquals("FORBIDDEN", code(() -> service.preferences()));
        identity(0, 0); assertEquals("FORBIDDEN", code(() -> service.preferences()));
        for (long id : List.of(3L, 999L)) {
            identity(id, 0);
            assertEquals("NOT_FOUND", code(() -> service.preferences()));
            assertEquals("NOT_FOUND", code(() -> tx.execute(s -> service.savePreferences(preferences(1)))));
            assertEquals("NOT_FOUND", code(() -> tx.execute(s -> service.saveProfile(profile(1)))));
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_profile", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_notification_preference", Integer.class));
    }

    @Test void avatarRequiresReadyOwnedClaimAndTheRequestUsesLoggedInOwner() {
        var ready = new FileReferenceVO(); ready.setFileId(42L); ready.setScene("AVATAR");
        ready.setStatus("READY"); ready.setUrl("https://images.example/avatar42.png");
        when(files.claim(any())).thenReturn(ServerResponseEntity.success(List.of(ready)));
        var input = profile(1); input.put("avatarFileId", "42");
        var saved = tx.execute(s -> service.saveProfile(input));
        assertEquals(ready.getUrl(), saved.avatarUrl());
        var captor = org.mockito.ArgumentCaptor.forClass(FileReferenceRequest.class); verify(files).claim(captor.capture());
        var request = captor.getValue(); assertEquals(0, request.getOwnerSysType()); assertEquals(1L, request.getOwnerUserId());
        assertEquals("1", request.getReferenceId()); assertEquals("USER_AVATAR", request.getReferenceType());
        assertNull(request.getTenantId()); assertEquals(List.of(42L), request.getFileIds());
        var clear = profile(2); clear.putNull("avatarFileId");
        when(files.release(any())).thenReturn(ServerResponseEntity.success());
        assertNull(tx.execute(s -> service.saveProfile(clear)).avatarUrl());
        verify(files).release(argThat(r -> r.getFileIds().equals(List.of(42L)) && r.getOwnerUserId().equals(1L)));
    }

    @Test void failedAvatarClaimRollsBackCasAndDoesNotReleaseAnExistingAvatar() {
        jdbc.update("INSERT INTO consumer_profile(user_id,avatar_file_id,avatar_url) VALUES(1,41,'https://images.example/old.png')");
        var processing = new FileReferenceVO(); processing.setFileId(42L); processing.setScene("AVATAR"); processing.setStatus("PROCESSING");
        when(files.claim(any())).thenReturn(ServerResponseEntity.success(List.of(processing)));
        var input = profile(1); input.put("avatarFileId", "42");
        assertEquals("FILE_NOT_READY", code(() -> tx.execute(s -> service.saveProfile(input))));
        assertEquals(1, service.profile().version()); assertEquals("原昵称", service.profile().nickname());
        assertEquals("https://images.example/old.png", service.profile().avatarUrl());
        verify(files, never()).release(any()); verifyNoInteractions(users);
    }

    @Test void oldAvatarReleaseFailureRollsBackTheEntireLocalProfileWrite() {
        jdbc.update("INSERT INTO consumer_profile(user_id,avatar_file_id,avatar_url) VALUES(1,41,'https://images.example/old.png')");
        when(files.release(any())).thenReturn(null);
        var input = profile(1); input.putNull("avatarFileId");
        assertEquals("SERVICE_UNAVAILABLE", code(() -> tx.execute(s -> service.saveProfile(input))));
        assertEquals(1, service.profile().version()); assertEquals("https://images.example/old.png", service.profile().avatarUrl());
        verifyNoInteractions(users);
    }

    @Test void userCacheEvictionRunsAfterCommitAndDoesNotEvictOnRollback() {
        var cache = caches.getCache(UserCacheNames.USER_INFO); cache.put(1L, "old");
        tx.execute(s -> { service.saveProfile(profile(1)); assertEquals("old", cache.get(1L, String.class)); s.setRollbackOnly(); return null; });
        assertEquals("old", cache.get(1L, String.class)); assertEquals(1, service.profile().version());
        tx.execute(s -> service.saveProfile(profile(1))); assertNull(cache.get(1L));
    }
}
