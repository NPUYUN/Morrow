package com.mall4j.cloud.multishop.controller.multishop;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.dto.ReturnAddressWrite;
import com.mall4j.cloud.multishop.service.ShopReturnAddressService;
import com.mall4j.cloud.multishop.vo.ReturnAddressVO;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/m/return-address")
public class ShopReturnAddressController {
    private final ShopReturnAddressService service;
    public ShopReturnAddressController(ShopReturnAddressService service){this.service=service;}
    @GetMapping public ServerResponseEntity<ReturnAddressVO> get(){return ServerResponseEntity.success(service.getMine());}
    @PutMapping public ServerResponseEntity<ReturnAddressVO> save(@RequestBody ReturnAddressWrite body){return ServerResponseEntity.success(service.saveMine(body));}
}
