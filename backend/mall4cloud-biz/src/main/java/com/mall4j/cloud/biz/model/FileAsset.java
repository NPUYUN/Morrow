package com.mall4j.cloud.biz.model;

import java.sql.Timestamp;

public record FileAsset(Long fileId, Integer ownerSysType, Long ownerUserId, Long tenantId,
                        String scene, String fileName, String declaredContentType, String contentType,
                        Long declaredSize, Long size, String declaredSha256, String sha256,
                        Boolean privateFile, String status, String bucketName, String stagingBucket, String stagingObjectKey,
                        String snapshotObjectKey, String objectKey, Timestamp expiresAt,
                        String completeKey, String completeSha256, String scanState, String failureCode,
                        Timestamp deletedAt, String contextId) { }
