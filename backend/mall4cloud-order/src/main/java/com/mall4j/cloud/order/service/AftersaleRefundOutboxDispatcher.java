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
    @org.springframework.beans.factory.annotation.Autowired private MerchantAftersaleService zeroSettlement;
    private final AftersaleMapper mapper;
    private final AftersaleRefundFeignClient payment;
    private final GlobalTransactionStatusResolver globalTransactions;
    private final GlobalRefundCommitWitness commitWitness;
    public AftersaleRefundOutboxDispatcher(AftersaleMapper mapper,AftersaleRefundFeignClient payment,
                                           GlobalTransactionStatusResolver globalTransactions,
                                           GlobalRefundCommitWitness commitWitness){
        this.mapper=mapper;this.payment=payment;this.globalTransactions=globalTransactions;this.commitWitness=commitWitness;
    }
    @Scheduled(fixedDelay=5000)
    @Transactional(rollbackFor=Exception.class)
    public void dispatch(){
        resolveGlobalPending();
        List<AftersaleRefundOutbox> batch=mapper.lockRefundOutbox(20);if(batch==null)return;
        for(AftersaleRefundOutbox item:batch){
            try{
                var authorization=mapper.getRefundAuthorization(item.getBusinessKey(),item.getAuthorizationId());
                if(authorization!=null && Long.valueOf(0).equals(authorization.getAmountFee())){zeroSettlement.settleZeroRefund(item.getBusinessKey(),item.getAuthorizationId());continue;}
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

    private void resolveGlobalPending(){
        List<AftersaleRefundOutbox> pending=mapper.listGlobalPendingRefundOutbox(50);
        if(pending==null)return;
        for(AftersaleRefundOutbox item:pending){
            try{
                String status=globalTransactions.status(item.getGlobalXid());
                if("Committed".equals(status))mapper.activateGlobalRefundOutbox(item.getAuthorizationId(),item.getGlobalXid());
                else if("Finished".equals(status)&&commitWitness.committed(item))
                    mapper.activateGlobalRefundOutbox(item.getAuthorizationId(),item.getGlobalXid());
                else if("Rollbacked".equals(status)||"TimeoutRollbacked".equals(status))
                    mapper.cancelGlobalRefundOutbox(item.getAuthorizationId(),item.getGlobalXid());
                else mapper.deferGlobalRefundOutbox(item.getAuthorizationId(),item.getGlobalXid());
            }catch(RuntimeException unknown){
                // Keep the row gated. A timeout or unavailable coordinator is not a rollback proof.
                mapper.deferGlobalRefundOutbox(item.getAuthorizationId(),item.getGlobalXid());
            }
        }
    }
}
