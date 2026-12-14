package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.product.dto.AftersaleStockRestockDTO;
import com.mall4j.cloud.api.product.feign.AftersaleStockRestockFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleRestockOutbox;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/** Product-side claims make replaying an unknown internal response safe. */
@Component
public class AftersaleStockRestockDispatcher {
    private final AftersaleMapper mapper;private final AftersaleStockRestockFeignClient product;
    public AftersaleStockRestockDispatcher(AftersaleMapper mapper,AftersaleStockRestockFeignClient product){this.mapper=mapper;this.product=product;}
    @Scheduled(fixedDelay=5000)
    @Transactional(rollbackFor=Exception.class)
    public void dispatch(){
        List<AftersaleRestockOutbox> rows=mapper.lockRestockOutbox(50);if(rows==null)return;
        for(AftersaleRestockOutbox row:rows){
            try{
                ServerResponseEntity<Boolean> response=product.restock(new AftersaleStockRestockDTO(row.getBusinessId(),row.getAftersaleId(),row.getOrderItemId(),row.getShopId(),row.getSkuId(),row.getQuantity(),row.getReason()));
                if(response!=null&&response.isSuccess()&&Boolean.TRUE.equals(response.getData()))mapper.updateRestockOutbox(row.getBusinessId(),"SENT");
                else mapper.updateRestockOutbox(row.getBusinessId(),"UNKNOWN");
            }catch(RuntimeException error){mapper.updateRestockOutbox(row.getBusinessId(),"UNKNOWN");}
        }
    }
}
