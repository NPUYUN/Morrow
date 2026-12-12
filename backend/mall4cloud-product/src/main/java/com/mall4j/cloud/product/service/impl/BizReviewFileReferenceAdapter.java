package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ReviewFileReferencePort;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Uses the file service's atomic claim endpoint and its verified public review-image URLs. */
@Component
public class BizReviewFileReferenceAdapter implements ReviewFileReferencePort {
    private final FileReferenceFeignClient fileReferenceFeignClient;

    public BizReviewFileReferenceAdapter(FileReferenceFeignClient fileReferenceFeignClient) {
        this.fileReferenceFeignClient = fileReferenceFeignClient;
    }
    @Override
    public void release(Long user,List<String> ids,String type,String referenceId){
        if(ids.isEmpty())return;
        var request=new FileReferenceRequest();request.setFileIds(ids.stream().map(Long::parseLong).toList());
        request.setScene("REVIEW");request.setReferenceType(type);request.setReferenceId(referenceId);
        request.setOwnerSysType(0);request.setOwnerUserId(user);request.setTenantId(null);
        var response=fileReferenceFeignClient.release(request);
        if(response==null || !response.isSuccess())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
    }

    @Override
    public List<ReadyFile> validateAndReference(Long userId, List<String> fileIds, String scene,
                                                String referenceType, String referenceId, String idempotencyKey) {
        FileReferenceRequest request = new FileReferenceRequest();
        try { request.setFileIds(fileIds.stream().map(Long::parseLong).toList()); }
        catch (RuntimeException exception) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", "imageFileIds", "图片ID无效"); }
        request.setScene(scene); request.setReferenceType(referenceType); request.setReferenceId(referenceId);
        request.setOwnerSysType(SysTypeEnum.ORDINARY.value()); request.setOwnerUserId(userId); request.setTenantId(null);
        ServerResponseEntity<List<FileReferenceVO>> response;
        try { response = fileReferenceFeignClient.claim(request); }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (response == null || !response.isSuccess() || response.getData() == null) {
            if (response != null && ("FILE_NOT_READY".equals(response.getCode()) || "NOT_FOUND".equals(response.getCode()))) {
                throw ApiV1Exception.rejected("FILE_NOT_READY");
            }
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if (response.getData().size() != fileIds.size()) throw ApiV1Exception.rejected("FILE_NOT_READY");
        HashMap<String, FileReferenceVO> byId = new HashMap<>();
        for (FileReferenceVO row : response.getData()) {
            if (row == null || row.getFileId() == null) throw ApiV1Exception.rejected("FILE_NOT_READY");
            byId.put(String.valueOf(row.getFileId()), row);
        }
        for (String id : fileIds) {
            FileReferenceVO row = byId.get(id);
            if (row == null || !Objects.equals(row.getScene(), scene) || !Objects.equals(row.getStatus(), "READY")) {
                throw ApiV1Exception.rejected("FILE_NOT_READY");
            }
            if (row.getUrl() == null || row.getUrl().isBlank()) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
        }
        return fileIds.stream().map(id -> new ReadyFile(id, byId.get(id).getUrl(), userId, scene, byId.get(id).getStatus())).toList();
    }
}
