package com.mall4j.cloud.product.service;

import java.util.List;

/** Implemented by the file-service integration owner; validation must atomically claim READY files. */
public interface ReviewFileReferencePort {
    List<ReadyFile> validateAndReference(Long userId, List<String> fileIds, String scene,
                                        String referenceType, String referenceId, String idempotencyKey);

    record ReadyFile(String fileId, String url, Long ownerUserId, String scene, String status) { }
}
