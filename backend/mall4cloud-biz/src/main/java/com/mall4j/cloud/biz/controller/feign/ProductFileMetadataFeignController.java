package com.mall4j.cloud.biz.controller.feign;

import com.mall4j.cloud.api.biz.dto.ProductFileMetadataQuery;
import com.mall4j.cloud.api.biz.vo.ProductFileMetadataVO;
import com.mall4j.cloud.biz.config.MinioTemplate;
import com.mall4j.cloud.biz.config.OssConfig;
import com.mall4j.cloud.biz.mapper.AttachFileMapper;
import com.mall4j.cloud.biz.model.AttachFile;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Internal read-only metadata bridge for product writes. */
@RestController
@RequestMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/attach_file")
public class ProductFileMetadataFeignController {
    private static final Pattern OBJECT_KEY = Pattern.compile("^[0-9]{4}/[0-9]{2}/[0-9]{2}/[0-9a-fA-F]{32}$");
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final long MAX_IMAGE_BYTES = 2L * 1024L * 1024L;
    @Autowired private AttachFileMapper attachFileMapper;
    @Autowired private MinioTemplate minioTemplate;
    @Autowired private OssConfig ossConfig;

    @PostMapping("/product_metadata")
    public ServerResponseEntity<List<ProductFileMetadataVO>> productMetadata(@RequestBody ProductFileMetadataQuery query) {
        if (query == null || query.getShopId() == null || query.getShopId() <= 0
                || query.getFileIds() == null || query.getFileIds().isEmpty() || query.getFileIds().size() > 509
                || new HashSet<>(query.getFileIds()).size() != query.getFileIds().size()) {
            return ServerResponseEntity.success(List.of());
        }
        List<AttachFile> records = attachFileMapper.getProductFilesByIdsAndShopId(query.getFileIds(), query.getShopId());
        List<ProductFileMetadataVO> result = new ArrayList<>();
        if (records == null) return ServerResponseEntity.success(result);
        for (AttachFile record : records) {
            String objectKey = objectKey(record.getFilePath());
            ProductFileMetadataVO metadata = new ProductFileMetadataVO();
            metadata.setFileId(record.getFileId());
            metadata.setShopId(record.getShopId());
            metadata.setReady(false);
            if (objectKey == null || record.getFileSize() == null || record.getFileSize() < 1
                    || record.getFileSize() > MAX_IMAGE_BYTES || record.getFileType() == null) {
                result.add(metadata);
                continue;
            }
            try {
                var object = minioTemplate.statObject(objectKey);
                String actualType = object.contentType() == null ? "" : object.contentType().toLowerCase(Locale.ROOT);
                if (!IMAGE_TYPES.contains(actualType) || !actualType.equalsIgnoreCase(record.getFileType())
                        || object.size() != record.getFileSize() || object.size() > MAX_IMAGE_BYTES) {
                    result.add(metadata);
                    continue;
                }
                metadata.setFilePath("/" + objectKey);
                metadata.setFileUrl(publicUrl(objectKey));
                metadata.setContentType(actualType);
                metadata.setFileSize(object.size());
                metadata.setReady(true);
                result.add(metadata);
            } catch (Exception ignored) {
                result.add(metadata);
            }
        }
        return ServerResponseEntity.success(result);
    }

    private String objectKey(String filePath) {
        if (filePath == null) return null;
        String normalized = filePath.startsWith("/") ? filePath.substring(1) : filePath;
        return OBJECT_KEY.matcher(normalized).matches() ? normalized : null;
    }

    private String publicUrl(String objectKey) {
        String endpoint = ossConfig.getPublicEndpoint();
        while (endpoint.endsWith("/")) endpoint = endpoint.substring(0, endpoint.length() - 1);
        return endpoint + "/" + ossConfig.getBucket() + "/" + objectKey;
    }
}
