package com.mall4j.cloud.platform.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.platform.service.NoticeService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static com.mall4j.cloud.common.util.BusinessInput.*;
@RestController @RequestMapping("/p/notices")
public class NoticeController {
    private final NoticeService service;
    public NoticeController(NoticeService service){this.service=service;}
    @GetMapping("/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(defaultValue="1") int pageNum,@RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String keyword,@RequestParam(required=false) Integer status){return ServerResponseEntity.success(service.page(pageNum,pageSize,keyword,status));}
    @GetMapping public ServerResponseEntity<Map<String,Object>> detail(@RequestParam String noticeId){return ServerResponseEntity.success(service.detail(id(noticeId)));}
    @PostMapping public ServerResponseEntity<Map<String,Object>> create(@RequestBody JsonNode input){return ServerResponseEntity.success(service.write(input,false));}
    @PutMapping public ServerResponseEntity<Map<String,Object>> update(@RequestBody JsonNode input){return ServerResponseEntity.success(service.write(input,true));}
    @DeleteMapping public ServerResponseEntity<Void> delete(@RequestParam String noticeId,@RequestParam int version){service.delete(id(noticeId),version);return ServerResponseEntity.success();}
}
