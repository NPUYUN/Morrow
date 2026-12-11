package com.mall4j.cloud.user.controller.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.user.service.ConsumerMessageService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/a/messages")
public class ConsumerMessageController {
    private final ConsumerMessageService service;
    public ConsumerMessageController(ConsumerMessageService service) { this.service = service; }
    @GetMapping("/page")
    public ServerResponseEntity<Map<String,Object>> page(@RequestParam(value="pageNum",defaultValue="1") int pageNum,
            @RequestParam(value="pageSize",defaultValue="20") int pageSize, @RequestParam(value="unreadOnly",defaultValue="false") boolean unreadOnly) {
        return ServerResponseEntity.success(service.page(pageNum, pageSize, unreadOnly));
    }
    @GetMapping("/unread-count")
    public ServerResponseEntity<Map<String,Long>> count() { return ServerResponseEntity.success(service.unreadCount()); }
    @PutMapping("/read")
    public ServerResponseEntity<Void> read(@RequestBody JsonNode input) {
        service.read(input); return ServerResponseEntity.success();
    }
}
