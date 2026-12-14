package com.mall4j.cloud.order.controller.platform;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.dto.platform.ArbitrationInput;
import com.mall4j.cloud.order.service.PlatformAftersaleService;
import com.mall4j.cloud.order.vo.app.AftersalePageVO;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/p/aftersales")
public class PlatformAftersaleController {
    private final PlatformAftersaleService service;
    public PlatformAftersaleController(PlatformAftersaleService service){this.service=service;}
    @GetMapping("/page")
    public ServerResponseEntity<AftersalePageVO> page(@RequestParam(required=false) Integer pageNum,
            @RequestParam(required=false) Integer pageSize,@RequestParam(required=false) String keyword,
            @RequestParam(required=false) String status,@RequestParam(required=false) String shopId){
        return ServerResponseEntity.success(service.page(AuthUserContext.get(),pageNum,pageSize,keyword,status,shopId));
    }
    @GetMapping("/{aftersaleId}")
    public ServerResponseEntity<AftersaleVO> detail(@PathVariable String aftersaleId){
        return ServerResponseEntity.success(service.detail(AuthUserContext.get(),aftersaleId));
    }
    @PostMapping("/{aftersaleId}/arbitrate")
    public ServerResponseEntity<AftersaleVO> arbitrate(@PathVariable String aftersaleId,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody ArbitrationInput request){
        return ServerResponseEntity.success(service.arbitrate(AuthUserContext.get(),aftersaleId,request,key));
    }
}
