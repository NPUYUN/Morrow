package com.mall4j.cloud.user.controller.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.user.vo.MemberIdentity;
import com.mall4j.cloud.api.user.feign.MemberFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.user.service.MemberService;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.id;

@RestController
public class MemberController implements MemberFeignClient {
    private final MemberService service;
    @Override public ServerResponseEntity<java.util.List<String>> activeLevelIds(){return ServerResponseEntity.success(service.activeLevelIds());}
    public MemberController(MemberService service) { this.service=service; }
    @Override public ServerResponseEntity<MemberIdentity> identity(long userId) { return ServerResponseEntity.success(service.identity(userId)); }
    @GetMapping("/p/members/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(value="pageNum",defaultValue="1") int page,@RequestParam(value="pageSize",defaultValue="20") int size,@RequestParam(value="keyword",required=false) String keyword,@RequestParam(value="status",required=false) Integer status) { return ServerResponseEntity.success(service.page(page,size,keyword,status)); }
    @GetMapping("/p/members/{userId}") public ServerResponseEntity<Map<String,Object>> detail(@PathVariable("userId") String user) { return ServerResponseEntity.success(service.detail(id(user))); }
    @PutMapping("/p/members/{userId}") public ServerResponseEntity<Map<String,Object>> update(@PathVariable("userId") String user,@RequestBody JsonNode body) { return ServerResponseEntity.success(service.update(id(user),body)); }
    @GetMapping("/p/member-levels") public ServerResponseEntity<List<Map<String,Object>>> platformLevels() { return ServerResponseEntity.success(service.levels(false)); }
    @GetMapping("/m/member-levels") public ServerResponseEntity<List<Map<String,Object>>> merchantLevels() { return ServerResponseEntity.success(service.levels(true)); }
    @PostMapping("/p/member-levels") public ServerResponseEntity<Map<String,Object>> createLevel(@RequestBody JsonNode body) { return ServerResponseEntity.success(service.saveLevel(body,false)); }
    @PutMapping("/p/member-levels") public ServerResponseEntity<Map<String,Object>> updateLevel(@RequestBody JsonNode body) { return ServerResponseEntity.success(service.saveLevel(body,true)); }
}
