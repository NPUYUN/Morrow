package com.mall4j.cloud.biz.mapper;

import com.mall4j.cloud.biz.model.FileAsset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class FileAssetMapper {
    private final JdbcTemplate jdbc;
    public FileAssetMapper(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public long insert(int sysType, long userId, Long tenantId, String scene, String contextId, String fileName,
                       String declaredType, long declaredSize, String declaredHash, boolean privateFile,
                       String bucket,
                       String stagingKey, Instant expiresAt) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO morrow_file_asset(owner_sys_type,owner_user_id,tenant_id,scene,context_id,file_name,
                      declared_content_type,declared_size,declared_sha256,private_file,status,staging_bucket,
                      staging_object_key,expires_at,scan_state,created_at,updated_at)
                    VALUES(?,?,?,?,?,?,?,?,?,?,'UPLOADING',?,?,?,'NOT_STARTED',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setInt(1, sysType); statement.setLong(2, userId);
            if (tenantId == null) statement.setNull(3, java.sql.Types.BIGINT); else statement.setLong(3, tenantId);
            statement.setString(4, scene); statement.setString(5, contextId); statement.setString(6, fileName); statement.setString(7, declaredType);
            statement.setLong(8, declaredSize); statement.setString(9, declaredHash); statement.setBoolean(10, privateFile);
            statement.setString(11, bucket); statement.setString(12, stagingKey); statement.setTimestamp(13, Timestamp.from(expiresAt));
            return statement;
        }, keyHolder);
        Number id = keyHolder.getKey();
        if (id == null) throw new IllegalStateException("File ID was not generated");
        return id.longValue();
    }

    public FileAsset find(long fileId, boolean lock) {
        return find(fileId, lock, false);
    }

    public FileAsset findIncludingDeleted(long fileId, boolean lock) {
        return find(fileId, lock, true);
    }

    private FileAsset find(long fileId, boolean lock, boolean includeDeleted) {
        String sql = "SELECT * FROM morrow_file_asset WHERE file_id=?" + (includeDeleted ? "" : " AND deleted_at IS NULL") + (lock ? " FOR UPDATE" : "");
        List<FileAsset> rows = jdbc.query(sql, (rs, row) -> new FileAsset(
                rs.getLong("file_id"), rs.getInt("owner_sys_type"), rs.getLong("owner_user_id"),
                nullableLong(rs, "tenant_id"), rs.getString("scene"), rs.getString("file_name"),
                rs.getString("declared_content_type"), rs.getString("content_type"), nullableLong(rs, "declared_size"),
                nullableLong(rs, "file_size"), rs.getString("declared_sha256"), rs.getString("sha256"),
                rs.getBoolean("private_file"), rs.getString("status"), rs.getString("bucket_name"), rs.getString("staging_bucket"),
                rs.getString("staging_object_key"), rs.getString("snapshot_object_key"), rs.getString("object_key"),
                rs.getTimestamp("expires_at"), rs.getString("complete_key"), rs.getString("complete_sha256"),
                rs.getString("scan_state"), rs.getString("failure_code"), rs.getTimestamp("deleted_at"), rs.getString("context_id")), fileId);
        return rows.stream().findFirst().orElse(null);
    }

    public void setSnapshot(long fileId, String key, String verifiedType, long size, String sha256,
                            String completeKey, String requestSha256) {
        jdbc.update("""
                UPDATE morrow_file_asset SET snapshot_object_key=?,content_type=?,file_size=?,sha256=?,
                  status='PROCESSING',scan_state='PENDING',complete_key=?,complete_sha256=?,updated_at=UTC_TIMESTAMP(3)
                WHERE file_id=? AND status='UPLOADING' AND complete_key IS NULL
                """, key, verifiedType, size, sha256, completeKey, requestSha256, fileId);
    }

    public void markRejected(long fileId, String completeKey, String completeSha256, String scanState, String failureCode) {
        jdbc.update("""
                UPDATE morrow_file_asset SET status='REJECTED',complete_key=COALESCE(complete_key,?),
                  complete_sha256=COALESCE(complete_sha256,?),scan_state=?,failure_code=?,updated_at=UTC_TIMESTAMP(3)
                WHERE file_id=? AND status IN ('UPLOADING','PROCESSING') AND deleted_at IS NULL
                """, completeKey, completeSha256, scanState, failureCode, fileId);
    }

    public int expireUploading(long fileId) {
        return jdbc.update("""
                UPDATE morrow_file_asset SET status='REJECTED',scan_state='EXPIRED',failure_code='FILE_NOT_READY',
                  updated_at=UTC_TIMESTAMP(3)
                WHERE file_id=? AND status='UPLOADING' AND complete_key IS NULL AND deleted_at IS NULL
                  AND expires_at<UTC_TIMESTAMP(3)
                """, fileId);
    }

    public int markReady(long fileId, String bucket, String objectKey) {
        return jdbc.update("""
                UPDATE morrow_file_asset SET status='READY',scan_state='CLEAN',bucket_name=?,object_key=?,
                  updated_at=UTC_TIMESTAMP(3) WHERE file_id=? AND status='PROCESSING' AND deleted_at IS NULL
                """, bucket, objectKey, fileId);
    }

    public List<FileAsset> findReadyProducts(List<Long> ids, long tenantId) {
        if (ids == null || ids.isEmpty()) return List.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(ids);
        params.add(tenantId);
        return jdbc.query("SELECT * FROM morrow_file_asset WHERE file_id IN (" + placeholders + ") " +
                        "AND tenant_id=? AND scene='PRODUCT' AND status='READY' AND deleted_at IS NULL",
                (rs, row) -> new FileAsset(rs.getLong("file_id"), rs.getInt("owner_sys_type"), rs.getLong("owner_user_id"),
                        nullableLong(rs, "tenant_id"), rs.getString("scene"), rs.getString("file_name"),
                        rs.getString("declared_content_type"), rs.getString("content_type"), nullableLong(rs, "declared_size"),
                        nullableLong(rs, "file_size"), rs.getString("declared_sha256"), rs.getString("sha256"),
                        rs.getBoolean("private_file"), rs.getString("status"), rs.getString("bucket_name"), rs.getString("staging_bucket"),
                        rs.getString("staging_object_key"), rs.getString("snapshot_object_key"), rs.getString("object_key"),
                        rs.getTimestamp("expires_at"), rs.getString("complete_key"), rs.getString("complete_sha256"),
                        rs.getString("scan_state"), rs.getString("failure_code"), rs.getTimestamp("deleted_at"), rs.getString("context_id")), params.toArray());
    }

    public int activeReferences(long fileId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM morrow_file_reference WHERE file_id=? AND released_at IS NULL", Integer.class, fileId);
        return count == null ? 0 : count;
    }

    public boolean hasReference(long fileId, String type, String referenceId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM morrow_file_reference WHERE file_id=? AND reference_type=? AND reference_id=? AND released_at IS NULL", Integer.class, fileId, type, referenceId);
        return count != null && count > 0;
    }

    public void claim(long fileId, String type, String referenceId, int sysType, long userId, Long tenantId, String scene) {
        if (!hasReference(fileId, type, referenceId)) jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO morrow_file_reference(file_id,reference_type,reference_id,owner_sys_type,owner_user_id,tenant_id,scene,created_at)
                VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(3))
                """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, fileId); statement.setString(2, type); statement.setString(3, referenceId);
            statement.setInt(4, sysType); statement.setLong(5, userId);
            if (tenantId == null) statement.setNull(6, java.sql.Types.BIGINT); else statement.setLong(6, tenantId);
            statement.setString(7, scene);
            return statement;
        }, new GeneratedKeyHolder());
    }

    public void release(long fileId, String type, String referenceId) {
        jdbc.update("UPDATE morrow_file_reference SET released_at=UTC_TIMESTAMP(3),active_reference=NULL WHERE file_id=? AND reference_type=? AND reference_id=? AND released_at IS NULL", fileId, type, referenceId);
    }

    public int softDelete(long fileId) {
        return jdbc.update("UPDATE morrow_file_asset SET deleted_at=UTC_TIMESTAMP(3),updated_at=UTC_TIMESTAMP(3) WHERE file_id=? AND deleted_at IS NULL", fileId);
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
