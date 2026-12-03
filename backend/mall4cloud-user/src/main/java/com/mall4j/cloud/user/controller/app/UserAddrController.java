package com.mall4j.cloud.user.controller.app;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.user.service.ConsumerAddressService;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@RestController("appUserAddrController")
@RequestMapping("/user_addr")
public class UserAddrController {
    private final ConsumerAddressService addresses;
    public UserAddrController(ConsumerAddressService addresses) { this.addresses=addresses; }
    private long userId() {
        var identity=AuthUserContext.get();
        if(identity==null || identity.getUserId()==null) throw ApiV1Exception.rejected("A00004");
        if(!Integer.valueOf(0).equals(identity.getSysType())) throw ApiV1Exception.rejected("FORBIDDEN");
        return identity.getUserId();
    }
    @GetMapping("/list") public ServerResponseEntity<List<Map<String,Object>>> list() { return ServerResponseEntity.success(addresses.list(userId())); }
    @GetMapping public ServerResponseEntity<Map<String,Object>> get(@RequestParam String addrId) { return ServerResponseEntity.success(addresses.get(userId(),addresses.id(addrId,"addrId"))); }
    @PostMapping public ServerResponseEntity<Map<String,Object>> create(@RequestBody JsonNode body) { return ServerResponseEntity.success(addresses.write(userId(),body,false)); }
    @PutMapping public ServerResponseEntity<Map<String,Object>> update(@RequestBody JsonNode body) { return ServerResponseEntity.success(addresses.write(userId(),body,true)); }
    @DeleteMapping public ServerResponseEntity<Void> delete(@RequestParam String addrId,@RequestParam String version) { addresses.delete(userId(),addresses.id(addrId,"addrId"),addresses.version(version)); return ServerResponseEntity.success(); }
}
