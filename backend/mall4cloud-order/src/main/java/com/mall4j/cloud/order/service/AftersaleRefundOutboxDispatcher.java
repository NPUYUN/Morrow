package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.dto.AftersaleRefundCreateDTO;
import com.mall4j.cloud.api.order.feign.AftersaleRefundFeignClient;
import com.mall4j.cloud.api.order.vo.AftersaleRefundVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Set;

/** Retries with the same stable aftersale business key; payment deduplicates and revalidates authorization. */
@Component
public class AftersaleRefundOutboxDispatcher {
    private final AftersaleMapper mapper;
    private final AftersaleRefundFeignClient payment;
    public AftersaleRefundOutboxDispatcher(AftersaleMapper mapper,AftersaleRefundFeignClient payment){this.mapper=mapper;this.payment=payment;}
    @Scheduled(fixedDelay=5000)
    @Transactional(rollbackFor=Exception.class)
    public void dispatch(){
        List<AftersaleRefundOutbox> batch=mapper.lockRefundOutbox(20);if(batch==null)return;
        for(AftersaleRefundOutbox item:batch){
            try{
                ServerResponseEntity<AftersaleRefundVO> response=payment.createOrRecover(new AftersaleRefundCreateDTO(item.getBusinessKey(),item.getAuthorizationId()));
                boolean accepted=response!=null&&response.isSuccess()&&response.getData()!=null
                        &&response.getData().refundId()!=null&&!response.getData().refundId().isBlank()
                        &&item.getBusinessKey().equals("aftersale:"+response.getData().aftersaleId())
                        &&response.getData().status()!=null&&Set.of("PENDING","PROCESSING","SUCCEEDED","FAILED","UNKNOWN").contains(response.getData().status());
                if(accepted)mapper.updateRefundOutbox(item.getAuthorizationId(),"SENT",null);
                else mapper.updateRefundOutbox(item.getAuthorizationId(),"UNKNOWN","SERVICE_UNAVAILABLE");
            }catch(RuntimeException error){mapper.updateRefundOutbox(item.getAuthorizationId(),"UNKNOWN","SERVICE_UNAVAILABLE");}
        }
    }
}
