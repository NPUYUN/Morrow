package com.mall4j.cloud.biz.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.dto.FileReferenceAccessRequest;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.api.biz.dto.ProductFileMetadataQuery;
import com.mall4j.cloud.api.biz.vo.ProductFileMetadataVO;
import com.mall4j.cloud.api.order.dto.AftersaleFileContextRequest;
import com.mall4j.cloud.api.order.feign.AftersaleFileContextFeignClient;
import com.mall4j.cloud.biz.config.MinioTemplate;
import com.mall4j.cloud.biz.config.OssConfig;
import com.mall4j.cloud.biz.dto.FileCompleteRequest;
import com.mall4j.cloud.biz.dto.FileCreateRequest;
import com.mall4j.cloud.biz.mapper.FileAssetMapper;
import com.mall4j.cloud.biz.model.FileAsset;
import com.mall4j.cloud.biz.vo.FileInfoVO;
import com.mall4j.cloud.biz.vo.FileUploadTicketVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import io.minio.StatObjectResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class FileAssetService {
    private static final Logger logger = LoggerFactory.getLogger(FileAssetService.class);
    private static final int TICKET_TTL_SECONDS = 300;
    private static final int PRIVATE_READ_TTL_SECONDS = 300;
    private final FileAssetMapper mapper;
    private final MinioTemplate storage;
    private final OssConfig oss;
    private final ClamAvFileScanner scanner;
    private final TransactionTemplate transaction;
    private final AftersaleFileContextFeignClient aftersaleFileContextClient;

    public FileAssetService(FileAssetMapper mapper, MinioTemplate storage, OssConfig oss,
                            ClamAvFileScanner scanner, PlatformTransactionManager manager,
                            AftersaleFileContextFeignClient aftersaleFileContextClient) {
        this.mapper = mapper; this.storage = storage; this.oss = oss; this.scanner = scanner;
        this.transaction = new TransactionTemplate(manager);
        this.aftersaleFileContextClient = aftersaleFileContextClient;
    }

    public FileUploadTicketVO createTicket(UserInfoInTokenBO identity, FileCreateRequest request) {
        requireIdentity(identity);
        if (request == null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "请求内容不能为空");
        if (request.hasUnknownFields()) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "请求包含不支持的字段");
        requireSceneOwner(identity, request.getScene());
        String contextId = validateContextForScene(request.getScene(), request.getContextId());
        String mime = normalizeMime(request.getContentType());
        long maxSize = FilePolicy.maxSize(request.getScene(), mime);
        if (maxSize == 0) throw ApiV1Exception.fieldError("FILE_TYPE_INVALID", "contentType", "此用途不支持该文件类型");
        if (request.getSize() == null || request.getSize() < 1 || request.getSize() > maxSize)
            throw ApiV1Exception.fieldError("FILE_TOO_LARGE", "size", "文件超过此用途允许的大小");
        if (request.getFileName() == null || request.getFileName().isBlank() || request.getFileName().length() > 200)
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "fileName", "文件名长度必须为1至200个字符");
        if (request.getSha256() == null || !request.getSha256().matches("[0-9a-f]{64}"))
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "sha256", "SHA-256格式无效");
        if ("AFTERSALE_INSPECTION".equals(request.getScene())) authorizeInspectionContext(identity, contextId, "UPLOAD", null);
        String bucket = oss.getPrivateBucket();
        if (bucket == null || bucket.isBlank()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        Instant expiry = Instant.now().plusSeconds(TICKET_TTL_SECONDS);
        String stagingKey = "morrow/staging/" + UUID.randomUUID();
        Long tenantId = identity.getSysType() == 1 ? identity.getTenantId() : null;
        long fileId = transaction.execute(status -> mapper.insert(identity.getSysType(), identity.getUserId(), tenantId,
                request.getScene(), contextId, request.getFileName().trim(), mime, request.getSize(), request.getSha256(),
                FilePolicy.isPrivate(request.getScene()), bucket, stagingKey, expiry));
        FileUploadTicketVO ticket = new FileUploadTicketVO();
        ticket.setFileId(fileId);
        ticket.setUploadUrl(storage.getPresignedPutUrl(bucket, stagingKey, TICKET_TTL_SECONDS, mime));
        ticket.setHeaders(Map.of("Content-Type", mime));
        ticket.setExpiresAt(expiry);
        ticket.setMaxSize(maxSize);
        return ticket;
    }

    public FileInfoVO complete(UserInfoInTokenBO identity, long fileId, FileCompleteRequest request, String idempotencyKey) {
        requireIdentity(identity);
        validateCompleteKey(idempotencyKey);
        if (request == null || request.hasUnknownFields()
                || request.getSha256() == null || !request.getSha256().matches("[0-9a-f]{64}"))
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "sha256", "SHA-256格式无效");
        FileAsset before = requireOwned(mapper.find(fileId, false), identity);
        verifyInspectionAssetContext(identity, before, "OWNED_READ", Long.toString(fileId));
        CompletionOutcome outcome = transaction.execute(status -> {
            FileAsset asset = requireOwned(mapper.find(fileId, true), identity);
            if (!java.util.Objects.equals(asset.contextId(), before.contextId())) throw ApiV1Exception.rejected("NOT_FOUND");
            String requestedHash = request.getSha256();
            if (asset.completeKey() != null) {
                if (!idempotencyKey.equals(asset.completeKey()) || !requestedHash.equals(asset.completeSha256()))
                    throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
                if ("REJECTED".equals(asset.status())) {
                    if ("INFECTED".equals(asset.scanState())) return new CompletionOutcome(fileId, null);
                    return new CompletionOutcome(fileId, asset.failureCode() == null ? "FILE_NOT_READY" : asset.failureCode());
                }
                return new CompletionOutcome(fileId, null);
            }
            if (!"UPLOADING".equals(asset.status())) throw ApiV1Exception.rejected("FILE_NOT_READY");
            if (asset.expiresAt() == null || asset.expiresAt().toInstant().isBefore(Instant.now())) {
                mapper.markRejected(fileId, idempotencyKey, requestedHash, "EXPIRED", "FILE_NOT_READY");
                return new CompletionOutcome(fileId, "FILE_NOT_READY");
            }
            if (!asset.declaredSha256().equals(requestedHash)) {
                mapper.markRejected(fileId, idempotencyKey, requestedHash, "HASH_MISMATCH", "FILE_HASH_MISMATCH");
                return new CompletionOutcome(fileId, "FILE_HASH_MISMATCH");
            }
            String snapshotKey = "morrow/quarantine/" + fileId;
            try {
                storage.copyObject(asset.stagingBucket(), asset.stagingObjectKey(), asset.stagingBucket(), snapshotKey);
                StatObjectResponse object = storage.statObject(asset.stagingBucket(), snapshotKey);
                if (object.size() != asset.declaredSize()) {
                    mapper.markRejected(fileId, idempotencyKey, requestedHash, "SIZE_MISMATCH", "FILE_TOO_LARGE");
                    removeQuietly(asset.stagingBucket(), snapshotKey);
                    return new CompletionOutcome(fileId, "FILE_TOO_LARGE");
                }
                String headerType = normalizeMime(object.contentType());
                if (!asset.declaredContentType().equals(headerType)
                        || object.size() > FilePolicy.maxSize(asset.scene(), asset.declaredContentType())) {
                    mapper.markRejected(fileId, idempotencyKey, requestedHash, "MIME_MISMATCH", "FILE_TYPE_INVALID");
                    removeQuietly(asset.stagingBucket(), snapshotKey);
                    return new CompletionOutcome(fileId, "FILE_TYPE_INVALID");
                }
                InspectedContent inspected = inspect(asset.stagingBucket(), snapshotKey);
                if (!asset.declaredContentType().equals(inspected.contentType())) {
                    mapper.markRejected(fileId, idempotencyKey, requestedHash, "CONTENT_MIME_MISMATCH", "FILE_TYPE_INVALID");
                    removeQuietly(asset.stagingBucket(), snapshotKey);
                    return new CompletionOutcome(fileId, "FILE_TYPE_INVALID");
                }
                if (!asset.declaredSha256().equals(inspected.sha256())) {
                    mapper.markRejected(fileId, idempotencyKey, requestedHash, "HASH_MISMATCH", "FILE_HASH_MISMATCH");
                    removeQuietly(asset.stagingBucket(), snapshotKey);
                    return new CompletionOutcome(fileId, "FILE_HASH_MISMATCH");
                }
                mapper.setSnapshot(fileId, snapshotKey, inspected.contentType(), inspected.size(), inspected.sha256(),
                        idempotencyKey, requestedHash);
                return new CompletionOutcome(fileId, null);
            } catch (ApiV1Exception e) {
                throw e;
            } catch (Exception e) {
                if (isMissingObject(e)) return new CompletionOutcome(fileId, "FILE_NOT_READY");
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
        });
        if (outcome == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (outcome.errorCode() != null) throw ApiV1Exception.rejected(outcome.errorCode());
        return finishAndRead(identity, fileId);
    }

    public FileInfoVO get(UserInfoInTokenBO identity, long fileId) {
        requireIdentity(identity);
        FileAsset asset = requireOwned(mapper.find(fileId, false), identity);
        verifyInspectionAssetContext(identity, asset, "OWNED_READ", Long.toString(fileId));
        if ("PROCESSING".equals(asset.status())) return finishAndRead(identity, fileId);
        if ("UPLOADING".equals(asset.status()) && asset.expiresAt() != null
                && asset.expiresAt().toInstant().isBefore(Instant.now())) {
            transaction.executeWithoutResult(tx -> mapper.expireUploading(fileId));
            asset = requireOwned(mapper.find(fileId, false), identity);
            if ("PROCESSING".equals(asset.status())) return finishAndRead(identity, fileId);
        }
        return toInfo(asset);
    }

    public void delete(UserInfoInTokenBO identity, long fileId) {
        requireIdentity(identity);
        FileAsset asset = transaction.execute(tx -> {
            FileAsset current = requireOwned(mapper.findIncludingDeleted(fileId, true), identity);
            if (current.deletedAt() == null) {
                if (mapper.activeReferences(fileId) > 0) throw ApiV1Exception.rejected("RESOURCE_IN_USE");
                mapper.softDelete(fileId);
            }
            return current;
        });
        try {
            if (asset.objectKey() != null) storage.removeObject(asset.bucketName(), asset.objectKey());
            if (asset.snapshotObjectKey() != null) storage.removeObject(asset.stagingBucket(), asset.snapshotObjectKey());
            if (asset.stagingObjectKey() != null) storage.removeObject(asset.stagingBucket(), asset.stagingObjectKey());
        } catch (Exception e) {
            logger.warn("File object deletion remains pending for fileId={}", fileId);
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    public List<FileReferenceVO> claimReferences(FileReferenceRequest request) {
        validateReferenceRequest(request);
        if ("ORDER_AFTERSALE_INSPECTION".equals(request.getReferenceType()))
            authorizeInspectionContext(request.getOperatorSysType(), request.getOperatorUserId(), request.getOperatorTenantId(),
                    request.getContextId(), "CLAIM", null);
        return transaction.execute(tx -> {
            List<FileReferenceVO> result = new ArrayList<>();
            for (Long id : sortedFileIds(request)) {
                FileAsset asset = mapper.find(id, true);
                requireReferenceOwner(asset, request);
                if (!"READY".equals(asset.status())) throw ApiV1Exception.rejected("FILE_NOT_READY");
                if ("ORDER_AFTERSALE_INSPECTION".equals(request.getReferenceType())
                        && (!Boolean.TRUE.equals(asset.privateFile()) || !"CLEAN".equals(asset.scanState())))
                    throw ApiV1Exception.rejected("FILE_NOT_READY");
                boolean inspection = "ORDER_AFTERSALE_INSPECTION".equals(request.getReferenceType());
                mapper.claim(id, request.getReferenceType(), request.getReferenceId(),
                        inspection ? asset.ownerSysType() : request.getOwnerSysType(),
                        inspection ? asset.ownerUserId() : request.getOwnerUserId(),
                        inspection ? asset.tenantId() : request.getTenantId(), request.getScene());
                FileReferenceVO info = new FileReferenceVO();
                info.setFileId(id); info.setScene(asset.scene()); info.setStatus(asset.status());
                info.setContentType(asset.contentType()); info.setSize(asset.size());
                info.setContextId(asset.contextId()); info.setPrivateFile(asset.privateFile()); info.setScanState(asset.scanState());
                if (!Boolean.TRUE.equals(asset.privateFile())) info.setUrl(publicUrl(asset.objectKey()));
                result.add(info);
            }
            return result;
        });
    }

    public void releaseReferences(FileReferenceRequest request) {
        validateReferenceRequest(request);
        if ("ORDER_AFTERSALE_INSPECTION".equals(request.getReferenceType()))
            throw ApiV1Exception.rejected("FORBIDDEN");
        transaction.executeWithoutResult(tx -> {
            for (Long id : sortedFileIds(request)) {
                FileAsset asset = mapper.find(id, true);
                requireReferenceOwner(asset, request);
                mapper.release(id, request.getReferenceType(), request.getReferenceId());
            }
        });
    }

    public String privateReferenceUrl(long fileId, String referenceType, String referenceId) {
        FileAsset asset = mapper.find(fileId, false);
        if (asset == null || !Boolean.TRUE.equals(asset.privateFile()) || !"READY".equals(asset.status())
                || !mapper.hasReference(fileId, referenceType, referenceId)) throw ApiV1Exception.rejected("NOT_FOUND");
        return storage.getPresignedGetUrl(asset.bucketName(), asset.objectKey(), PRIVATE_READ_TTL_SECONDS);
    }

    public String privateReferenceUrl(FileReferenceAccessRequest request) {
        if (request == null || request.getFileId() == null || request.getFileId() <= 0
                || request.getReferenceType() == null || request.getReferenceId() == null)
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        if (!"ORDER_AFTERSALE_INSPECTION".equals(request.getReferenceType()))
            return privateReferenceUrl(request.getFileId(), request.getReferenceType(), request.getReferenceId());
        boolean merchant = Integer.valueOf(1).equals(request.getOperatorSysType());
        boolean platform = Integer.valueOf(2).equals(request.getOperatorSysType());
        if ((!merchant && !platform)
                || request.getOperatorUserId() == null || request.getOperatorUserId() <= 0
                || (merchant && (request.getOperatorTenantId() == null || request.getOperatorTenantId() <= 0))
                || (platform && request.getOperatorTenantId() != null && request.getOperatorTenantId() != 0)
                || request.getContextId() == null || !request.getContextId().equals(request.getReferenceId()))
            throw ApiV1Exception.rejected("NOT_FOUND");
        authorizeInspectionContext(request.getOperatorSysType(), request.getOperatorUserId(), request.getOperatorTenantId(),
                request.getContextId(), "READ", Long.toString(request.getFileId()));
        FileAsset asset = mapper.find(request.getFileId(), false);
        if (asset == null || !Boolean.TRUE.equals(asset.privateFile()) || !"READY".equals(asset.status())
                || !"CLEAN".equals(asset.scanState()) || !"AFTERSALE_INSPECTION".equals(asset.scene())
                || !request.getContextId().equals(asset.contextId())
                || (merchant && !java.util.Objects.equals(request.getOperatorTenantId(), asset.tenantId()))
                || !mapper.hasReference(request.getFileId(), request.getReferenceType(), request.getReferenceId()))
            throw ApiV1Exception.rejected("NOT_FOUND");
        return storage.getPresignedGetUrl(asset.bucketName(), asset.objectKey(), PRIVATE_READ_TTL_SECONDS);
    }

    public List<ProductFileMetadataVO> productMetadata(ProductFileMetadataQuery query) {
        if (query == null || query.getShopId() == null || query.getShopId() <= 0 || query.getFileIds() == null
                || query.getFileIds().isEmpty() || query.getFileIds().size() > 509
                || new HashSet<>(query.getFileIds()).size() != query.getFileIds().size()
                || query.getFileIds().stream().anyMatch(id -> id == null || id <= 0)) return List.of();
        List<FileAsset> assets = mapper.findReadyProducts(query.getFileIds(), query.getShopId());
        List<ProductFileMetadataVO> result = new ArrayList<>();
        for (FileAsset asset : assets) {
            ProductFileMetadataVO vo = new ProductFileMetadataVO();
            vo.setFileId(asset.fileId()); vo.setShopId(asset.tenantId()); vo.setReady(true);
            vo.setContentType(asset.contentType()); vo.setFileSize(asset.size());
            vo.setFilePath("/" + asset.objectKey()); vo.setFileUrl(publicUrl(asset.objectKey()));
            result.add(vo);
        }
        return result;
    }

    private FileInfoVO finishAndRead(UserInfoInTokenBO identity, long fileId) {
        FileAsset asset = mapper.find(fileId, false);
        requireOwned(asset, identity);
        if ("PROCESSING".equals(asset.status()) && scanner.isConfigured()) {
            ClamAvFileScanner.Result scanResult;
            try (InputStream input = storage.getObject(asset.stagingBucket(), asset.snapshotObjectKey())) {
                scanResult = scanner.scan(input);
            } catch (Exception e) {
                scanResult = ClamAvFileScanner.Result.UNAVAILABLE;
            }
            if (scanResult == ClamAvFileScanner.Result.CLEAN) {
                String targetBucket = Boolean.TRUE.equals(asset.privateFile()) ? oss.getPrivateBucket() : oss.getBucket();
                // Each publication owns its candidate. A losing scan must never remove another scan's READY object.
                String targetKey = "morrow/ready/" + asset.ownerSysType() + "/" + asset.ownerUserId() + "/" + asset.fileId() + "/" + UUID.randomUUID();
                try {
                    Integer changed = transaction.execute(tx -> {
                        FileAsset current = mapper.find(fileId, true);
                        if (current == null || !"PROCESSING".equals(current.status())
                                || !java.util.Objects.equals(current.snapshotObjectKey(), asset.snapshotObjectKey())) return 0;
                        try {
                            storage.copyObject(current.stagingBucket(), current.snapshotObjectKey(), targetBucket, targetKey);
                        } catch (Exception e) {
                            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                        }
                        return mapper.markReady(fileId, targetBucket, targetKey);
                    });
                    if (changed == null || changed == 0) removeQuietly(targetBucket, targetKey);
                } catch (Exception e) {
                    throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                }
            } else if (scanResult == ClamAvFileScanner.Result.INFECTED) {
                Boolean rejected = transaction.execute(tx -> {
                    FileAsset current = mapper.find(fileId, true);
                    if (current == null || !"PROCESSING".equals(current.status())
                            || !java.util.Objects.equals(current.snapshotObjectKey(), asset.snapshotObjectKey())) return false;
                    mapper.markRejected(fileId, asset.completeKey(), asset.completeSha256(), "INFECTED", null);
                    return true;
                });
                if (Boolean.TRUE.equals(rejected)) removeQuietly(asset.stagingBucket(), asset.snapshotObjectKey());
            }
        }
        return toInfo(requireOwned(mapper.find(fileId, false), identity));
    }

    private FileInfoVO toInfo(FileAsset asset) {
        if (asset == null) throw ApiV1Exception.rejected("NOT_FOUND");
        FileInfoVO info = new FileInfoVO();
        info.setFileId(asset.fileId()); info.setContentType(asset.contentType() == null ? asset.declaredContentType() : asset.contentType());
        info.setSize(asset.size() == null ? asset.declaredSize() : asset.size()); info.setStatus(asset.status());
        if (asset.expiresAt() != null && "UPLOADING".equals(asset.status())) info.setExpiresAt(asset.expiresAt().toInstant());
        if ("READY".equals(asset.status())) {
            if (Boolean.TRUE.equals(asset.privateFile())) info.setUrl(storage.getPresignedGetUrl(asset.bucketName(), asset.objectKey(), PRIVATE_READ_TTL_SECONDS));
            else info.setUrl(publicUrl(asset.objectKey()));
        }
        return info;
    }

    private String publicUrl(String objectKey) {
        String endpoint = oss.getPublicEndpoint();
        while (endpoint.endsWith("/")) endpoint = endpoint.substring(0, endpoint.length() - 1);
        return endpoint + "/" + oss.getBucket() + "/" + objectKey;
    }

    private FileAsset requireOwned(FileAsset asset, UserInfoInTokenBO identity) {
        if (asset == null || !asset.ownerSysType().equals(identity.getSysType())
                || !asset.ownerUserId().equals(identity.getUserId())
                || !java.util.Objects.equals(asset.tenantId(), identity.getSysType() == 1 ? identity.getTenantId() : null))
            throw ApiV1Exception.rejected("NOT_FOUND");
        return asset;
    }

    private void requireIdentity(UserInfoInTokenBO identity) {
        if (identity == null || identity.getSysType() == null || identity.getUserId() == null
                || identity.getUserId() <= 0 || identity.getSysType() < 0 || identity.getSysType() > 2
                || (identity.getSysType() == 1 && (identity.getTenantId() == null || identity.getTenantId() <= 0)))
            throw ApiV1Exception.rejected("A00004");
    }

    private void requireSceneOwner(UserInfoInTokenBO identity, String scene) {
        boolean allowed = switch (scene == null ? "" : scene) {
            case "AVATAR" -> true;
            case "PRODUCT" -> identity.getSysType() == 1;
            // Platform catalog images use the same public image policy; ownership remains uploader-only.
            case "SHOP_BANNER" -> identity.getSysType() == 1 || identity.getSysType() == 2;
            case "AFTERSALE_INSPECTION" -> identity.getSysType() == 1;
            // A consumer uploads qualifications before a shop (and merchant identity) exists.
            case "SHOP_QUALIFICATION" -> identity.getSysType() == 0 || identity.getSysType() == 1;
            case "REVIEW", "AFTERSALE" -> identity.getSysType() == 0;
            case "INVOICE" -> identity.getSysType() == 1;
            default -> false;
        };
        if (!allowed) throw ApiV1Exception.rejected("FORBIDDEN");
    }

    private void validateCompleteKey(String key) {
        if (key == null || key.length() < 16 || key.length() > 128 || !key.matches("[A-Za-z0-9_-]+"))
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "Idempotency-Key", "幂等键格式无效");
    }

    private void validateReferenceRequest(FileReferenceRequest request) {
        if (request == null || request.getFileIds() == null || request.getFileIds().isEmpty() || request.getFileIds().size() > 9
                || new HashSet<>(request.getFileIds()).size() != request.getFileIds().size()
                || request.getFileIds().stream().anyMatch(id -> id == null || id <= 0)
                || request.getReferenceType() == null || !request.getReferenceType().matches("[A-Z_]{2,32}")
                || request.getReferenceId() == null || !request.getReferenceId().matches("[A-Za-z0-9_-]{1,80}")
                || request.getScene() == null || request.getOwnerSysType() == null || request.getOwnerUserId() == null
                || request.getOwnerUserId() <= 0 || request.getOwnerSysType() < 0 || request.getOwnerSysType() > 2
                || (request.getOwnerSysType() == 1 && (request.getTenantId() == null || request.getTenantId() <= 0))
                || (request.getOwnerSysType() != 1 && request.getTenantId() != null)
                || !validReferenceScene(request.getReferenceType(), request.getScene()))
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        if ("ORDER_INVOICE".equals(request.getReferenceType()) && !Integer.valueOf(1).equals(request.getOwnerSysType())) throw ApiV1Exception.rejected("FORBIDDEN");
        if ("USER_AVATAR".equals(request.getReferenceType())
                && (!Integer.valueOf(0).equals(request.getOwnerSysType())
                || !Long.toString(request.getOwnerUserId()).equals(request.getReferenceId())))
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        if ("ORDER_AFTERSALE_INSPECTION".equals(request.getReferenceType())
                && (request.getContextId() == null || !request.getContextId().matches("[1-9][0-9]{0,18}")
                || !request.getContextId().equals(request.getReferenceId())
                || !Integer.valueOf(1).equals(request.getOwnerSysType())
                || !Integer.valueOf(1).equals(request.getOperatorSysType())
                || request.getOperatorUserId() == null || request.getOperatorUserId() <= 0
                || request.getOperatorTenantId() == null || request.getOperatorTenantId() <= 0
                || !java.util.Objects.equals(request.getTenantId(), request.getOperatorTenantId())))
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
        if (!"ORDER_AFTERSALE_INSPECTION".equals(request.getReferenceType())
                && (request.getContextId() != null || request.getOperatorSysType() != null
                || request.getOperatorUserId() != null || request.getOperatorTenantId() != null))
            throw ApiV1Exception.rejected("VALIDATION_FAILED");
    }

    private List<Long> sortedFileIds(FileReferenceRequest request) {
        return request.getFileIds().stream().sorted().toList();
    }

    private boolean validReferenceScene(String referenceType, String scene) {
        return switch (referenceType) {
            case "ORDER_AFTERSALE" -> "AFTERSALE".equals(scene);
            case "ORDER_AFTERSALE_INSPECTION" -> "AFTERSALE_INSPECTION".equals(scene);
            case "PRODUCT_REVIEW" -> "REVIEW".equals(scene);
            case "ORDER_INVOICE" -> "INVOICE".equals(scene);
            case "USER_AVATAR" -> "AVATAR".equals(scene);
            case "SHOP_APPLICATION" -> "SHOP_QUALIFICATION".equals(scene);
            case "PRODUCT_IMAGE" -> "PRODUCT".equals(scene);
            case "SHOP_BANNER" -> "SHOP_BANNER".equals(scene);
            default -> false;
        };
    }

    private void requireReferenceOwner(FileAsset asset, FileReferenceRequest request) {
        // Product images belong to the merchant's catalog. An authorized employee may maintain
        // a colleague's image through the authenticated product service, which validates the SPU
        // and shop before calling this bridge. Public file reads/deletes remain uploader-only.
        boolean merchantProduct = "PRODUCT_IMAGE".equals(request.getReferenceType())
                && "PRODUCT".equals(request.getScene()) && Integer.valueOf(1).equals(request.getOwnerSysType());
        boolean inspection = "ORDER_AFTERSALE_INSPECTION".equals(request.getReferenceType());
        if (asset == null || !asset.ownerSysType().equals(request.getOwnerSysType())
                || (!merchantProduct && !inspection && !asset.ownerUserId().equals(request.getOwnerUserId()))
                || !java.util.Objects.equals(asset.tenantId(), request.getOwnerSysType() == 1 ? request.getTenantId() : null)
                || !asset.scene().equals(request.getScene())
                || (inspection && (!Boolean.TRUE.equals(asset.privateFile())
                || !java.util.Objects.equals(asset.contextId(), request.getContextId()))))
            throw ApiV1Exception.rejected("NOT_FOUND");
    }

    private String validateContextForScene(String scene, String contextId) {
        if ("AFTERSALE_INSPECTION".equals(scene)) {
            if (contextId == null || !contextId.matches("[1-9][0-9]{0,18}"))
                throw ApiV1Exception.fieldError("VALIDATION_FAILED", "contextId", "验货上传必须提供售后ID上下文");
            try { Long.parseLong(contextId); }
            catch (NumberFormatException ex) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", "contextId", "售后ID超出范围"); }
            return contextId;
        }
        if (contextId != null) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "contextId", "此用途不接受contextId");
        return null;
    }

    private void verifyInspectionAssetContext(UserInfoInTokenBO identity, FileAsset asset, String action, String fileId) {
        if (asset != null && "AFTERSALE_INSPECTION".equals(asset.scene())) {
            if (asset.contextId() == null) throw ApiV1Exception.rejected("NOT_FOUND");
            authorizeInspectionContext(identity, asset.contextId(), action, fileId);
        }
    }

    private void authorizeInspectionContext(UserInfoInTokenBO identity, String contextId, String action, String fileId) {
        if (identity == null) throw ApiV1Exception.rejected("FORBIDDEN");
        authorizeInspectionContext(identity.getSysType(), identity.getUserId(), identity.getTenantId(), contextId, action, fileId);
    }

    private void authorizeInspectionContext(Integer sysType, Long userId, Long tenantId,
                                            String contextId, String action, String fileId) {
        AftersaleFileContextRequest request = new AftersaleFileContextRequest();
        request.setAftersaleId(contextId); request.setFileId(fileId); request.setAction(action);
        request.setOperatorSysType(sysType); request.setOperatorUserId(userId); request.setOperatorTenantId(tenantId);
        final com.mall4j.cloud.common.response.ServerResponseEntity<Boolean> response;
        try { response = aftersaleFileContextClient.authorize(request); }
        catch (RuntimeException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (response == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!response.isSuccess()) {
            String code = response.getCode();
            if (code != null && java.util.Set.of("FORBIDDEN", "NOT_FOUND", "AFTERSALE_STATE_CONFLICT", "VALIDATION_FAILED").contains(code))
                throw ApiV1Exception.rejected(code);
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if (!Boolean.TRUE.equals(response.getData())) throw ApiV1Exception.rejected("NOT_FOUND");
    }

    private InspectedContent inspect(String bucket, String objectKey) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] head = new byte[32]; int headLength = 0; long size = 0;
        try (InputStream input = storage.getObject(bucket, objectKey)) {
            byte[] buffer = new byte[64 * 1024]; int count;
            while ((count = input.read(buffer)) != -1) {
                if (count == 0) continue;
                digest.update(buffer, 0, count); size += count;
                int copy = Math.min(count, head.length - headLength);
                if (copy > 0) { System.arraycopy(buffer, 0, head, headLength, copy); headLength += copy; }
                if (size > 52_428_800L) throw ApiV1Exception.rejected("FILE_TOO_LARGE");
            }
        }
        String type = FilePolicy.sniff(java.util.Arrays.copyOf(head, headLength));
        return new InspectedContent(type, size, HexFormat.of().formatHex(digest.digest()));
    }

    private static String normalizeMime(String value) { return value == null ? "" : value.trim().toLowerCase(Locale.ROOT); }

    private boolean isMissingObject(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof io.minio.errors.ErrorResponseException minioError
                    && minioError.errorResponse() != null
                    && ("NoSuchKey".equals(minioError.errorResponse().code())
                    || "NoSuchObject".equals(minioError.errorResponse().code())) ) return true;
        }
        return false;
    }

    private void removeQuietly(String bucket, String key) {
        if (bucket == null || bucket.isBlank() || key == null || key.isBlank()) return;
        try { storage.removeObject(bucket, key); } catch (Exception ignored) { /* later cleanup may remove orphan objects */ }
    }

    private record InspectedContent(String contentType, long size, String sha256) { }
    private record CompletionOutcome(long fileId, String errorCode) { }
}
