package com.mall4j.cloud.biz.controller;

import com.mall4j.cloud.biz.dto.FileCompleteRequest;
import com.mall4j.cloud.biz.dto.FileCreateRequest;
import com.mall4j.cloud.biz.service.FileAssetService;
import com.mall4j.cloud.biz.vo.FileInfoVO;
import com.mall4j.cloud.biz.vo.FileUploadTicketVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/a/files")
public class FilesController {
    private final FileAssetService files;
    public FilesController(FileAssetService files) { this.files = files; }

    @PostMapping("/upload-ticket")
    public ServerResponseEntity<FileUploadTicketVO> uploadTicket(@Valid @RequestBody FileCreateRequest request) {
        return ServerResponseEntity.success(files.createTicket(AuthUserContext.get(), request));
    }

    @PostMapping("/{fileId}/complete")
    public ServerResponseEntity<FileInfoVO> complete(@PathVariable String fileId,
            @Valid @RequestBody FileCompleteRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return ServerResponseEntity.success(files.complete(AuthUserContext.get(), id(fileId), request, idempotencyKey));
    }

    @GetMapping("/{fileId}")
    public ServerResponseEntity<FileInfoVO> get(@PathVariable String fileId) {
        return ServerResponseEntity.success(files.get(AuthUserContext.get(), id(fileId)));
    }

    @DeleteMapping("/{fileId}")
    public ServerResponseEntity<Void> delete(@PathVariable String fileId) {
        files.delete(AuthUserContext.get(), id(fileId));
        return ServerResponseEntity.success();
    }

    private long id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}"))
            throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError("VALIDATION_FAILED", "fileId", "文件ID格式无效");
        try { return Long.parseLong(value); }
        catch (NumberFormatException ignored) {
            throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError("VALIDATION_FAILED", "fileId", "文件ID超出范围");
        }
    }
}
