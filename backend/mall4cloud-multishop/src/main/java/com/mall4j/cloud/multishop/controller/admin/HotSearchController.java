package com.mall4j.cloud.multishop.controller.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.HotSearchManagementService;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController("adminHotSearchController")
@RequestMapping("/admin/hot_search")
public class HotSearchController {

    private final HotSearchManagementService content;

    public HotSearchController(HotSearchManagementService content) {
        this.content = content;
    }

    @GetMapping("/page")
    public ServerResponseEntity<Map<String, Object>> page(
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String title,
            @RequestParam(required = false) String content,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String keyword) {
        return ServerResponseEntity.success(
                this.content.page(pageNum, pageSize, keyword, title, content, status));
    }

    @GetMapping
    public ServerResponseEntity<Map<String, Object>> detail(@RequestParam long hotSearchId) {
        return ServerResponseEntity.success(content.detail(hotSearchId));
    }

    @PostMapping
    public ServerResponseEntity<Map<String, Object>> create(@RequestBody JsonNode body) {
        return ServerResponseEntity.success(content.save(body, false));
    }

    @PutMapping
    public ServerResponseEntity<Map<String, Object>> update(@RequestBody JsonNode body) {
        return ServerResponseEntity.success(content.save(body, true));
    }

    @DeleteMapping
    public ServerResponseEntity<Void> delete(
            @RequestParam long hotSearchId, @RequestParam long version) {
        content.delete(hotSearchId, version);
        return ServerResponseEntity.success();
    }
}
