package com.mall4j.cloud.biz.controller.feign;

import com.mall4j.cloud.api.biz.dto.FileReferenceAccessRequest;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.biz.service.FileAssetService;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/files/references")
public class FileReferenceFeignController {
    private final FileAssetService files;
    public FileReferenceFeignController(FileAssetService files) { this.files = files; }

    @PostMapping("/claim")
    public ServerResponseEntity<List<FileReferenceVO>> claim(@RequestBody FileReferenceRequest request) {
        return ServerResponseEntity.success(files.claimReferences(request));
    }

    @PostMapping("/release")
    public ServerResponseEntity<Void> release(@RequestBody FileReferenceRequest request) {
        files.releaseReferences(request);
        return ServerResponseEntity.success();
    }

    @PostMapping("/access")
    public ServerResponseEntity<String> access(@RequestBody FileReferenceAccessRequest request) {
        if (request == null || request.getFileId() == null || request.getReferenceType() == null || request.getReferenceId() == null)
            return ServerResponseEntity.fail("VALIDATION_FAILED", "invalid reference");
        return ServerResponseEntity.success(files.privateReferenceUrl(request.getFileId(), request.getReferenceType(), request.getReferenceId()));
    }
}
