package com.mall4j.cloud.multishop.controller;
import com.mall4j.cloud.api.multishop.dto.*;
import com.mall4j.cloud.api.multishop.vo.ActivityOffer;
import com.mall4j.cloud.api.multishop.feign.ActivityTransactionFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.ActivityTransactionService;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;
@RestController public class ActivityTransactionController implements ActivityTransactionFeignClient {
 private final ActivityTransactionService service;public ActivityTransactionController(ActivityTransactionService service){this.service=service;}
 @Override public ServerResponseEntity<List<ActivityOffer>> preview(ActivityPreviewRequest request){return ServerResponseEntity.success(service.preview(request));}
 @Override public ServerResponseEntity<Map<String,Object>> reserve(ActivityReservationRequest request){return ServerResponseEntity.success(service.reserve(request));}
 @Override public ServerResponseEntity<Map<String,Object>> consume(ActivitySettlementRequest request){return ServerResponseEntity.success(service.settle(request,true));}
 @Override public ServerResponseEntity<Map<String,Object>> release(ActivitySettlementRequest request){return ServerResponseEntity.success(service.settle(request,false));}
}
