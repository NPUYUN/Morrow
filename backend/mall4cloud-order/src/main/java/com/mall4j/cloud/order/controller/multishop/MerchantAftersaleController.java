package com.mall4j.cloud.order.controller.multishop;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.dto.merchant.ReturnInspectionInput;
import com.mall4j.cloud.order.dto.merchant.ReviewDecisionInput;
import com.mall4j.cloud.order.service.MerchantAftersaleService;
import com.mall4j.cloud.order.vo.app.AftersalePageVO;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/m/aftersales")
public class MerchantAftersaleController {
    private final MerchantAftersaleService service;
    public MerchantAftersaleController(MerchantAftersaleService service){this.service=service;}

    @GetMapping("/page")
    public ServerResponseEntity<AftersalePageVO> page(@RequestParam(required=false) Integer pageNum,
                                                       @RequestParam(required=false) Integer pageSize,
                                                       @RequestParam(required=false) String keyword,
                                                       @RequestParam(required=false) String status){
        return ServerResponseEntity.success(service.page(AuthUserContext.get(),pageNum,pageSize,keyword,status));
    }
    @GetMapping("/{aftersaleId}")
    public ServerResponseEntity<AftersaleVO> detail(@PathVariable String aftersaleId){
        return ServerResponseEntity.success(service.detail(AuthUserContext.get(),aftersaleId));
    }
    @PostMapping("/{aftersaleId}/review")
    public ServerResponseEntity<AftersaleVO> review(@PathVariable String aftersaleId,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody ReviewDecisionInput request){
        return ServerResponseEntity.success(service.review(AuthUserContext.get(),aftersaleId,request,key));
    }
    @PostMapping("/{aftersaleId}/inspect")
    public ServerResponseEntity<AftersaleVO> inspect(@PathVariable String aftersaleId,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody ReturnInspectionInput request){
        return ServerResponseEntity.success(service.inspect(AuthUserContext.get(),aftersaleId,request,key));
    }
}
