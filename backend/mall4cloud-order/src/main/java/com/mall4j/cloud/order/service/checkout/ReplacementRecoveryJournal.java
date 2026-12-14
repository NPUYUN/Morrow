package com.mall4j.cloud.order.service.checkout;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.scheduling.annotation.*;
import org.springframework.beans.factory.ObjectProvider;
import java.util.*;
import java.time.Instant;
@Service
@EnableScheduling
public class ReplacementRecoveryJournal {
 private final JdbcTemplate jdbc;private final ObjectProvider<CheckoutService> checkout;
 public ReplacementRecoveryJournal(JdbcTemplate jdbc,ObjectProvider<CheckoutService> checkout){this.jdbc=jdbc;this.checkout=checkout;}
 @Transactional(propagation=Propagation.REQUIRES_NEW,rollbackFor=Exception.class)
 public void accept(long user,String key,CheckoutQuoteEntity quote,CheckoutQuoteSnapshot snapshot){
  var old=jdbc.queryForList("SELECT user_id,idempotency_key FROM checkout_replacement_recovery WHERE quote_id=?",quote.getQuoteId());
  if(!old.isEmpty()){if(((Number)old.get(0).get("user_id")).longValue()!=user||!key.equals(old.get(0).get("idempotency_key")))throw new CheckoutException("IDEMPOTENCY_CONFLICT","重报价已绑定提交意图");return;}
  if(quote.getExpiresAtEpochMs()==null||quote.getExpiresAtEpochMs()<=Instant.now().toEpochMilli())throw new CheckoutException("QUOTE_EXPIRED","报价已过期");
  jdbc.update("INSERT IGNORE INTO checkout_replacement_recovery(quote_id,user_id,idempotency_key,source_group) VALUES(?,?,?,?)",quote.getQuoteId(),user,key,snapshot.sourcePaymentGroupId());
 }
 public boolean prepared(String quote){return !jdbc.queryForList("SELECT quote_id FROM checkout_replacement_recovery WHERE quote_id=? AND prepared=1 AND status='PENDING'",quote).isEmpty();}
 @Transactional(propagation=Propagation.REQUIRES_NEW,rollbackFor=Exception.class)
 public void prepare(String quote){if(jdbc.update("UPDATE checkout_replacement_recovery SET prepared=1 WHERE quote_id=? AND status='PENDING'",quote)!=1)throw new CheckoutException("REQUEST_IN_PROGRESS","恢复意图不可确认");}
 @Transactional(propagation=Propagation.REQUIRES_NEW,readOnly=true)
 public boolean sourceBusy(String source){return !jdbc.queryForList("SELECT quote_id FROM checkout_replacement_recovery WHERE source_group=? AND prepared=1 AND status='PENDING' LIMIT 1",source).isEmpty();}
 @Transactional(propagation=Propagation.REQUIRES_NEW,readOnly=true)
 public boolean sourceBusyExcept(String source,String quote){return !jdbc.queryForList("SELECT quote_id FROM checkout_replacement_recovery WHERE source_group=? AND quote_id<>? AND prepared=1 AND status='PENDING' LIMIT 1",source,quote).isEmpty();}
 @Scheduled(fixedDelayString="${morrow.checkout.replacement-recovery-ms:10000}")
 public void recover(){
  for(var row:jdbc.queryForList("SELECT quote_id,user_id,idempotency_key FROM checkout_replacement_recovery WHERE status='PENDING' AND next_attempt_at<=UTC_TIMESTAMP(3) ORDER BY created_at LIMIT 20")){
   String quote=row.get("quote_id").toString();long user=((Number)row.get("user_id")).longValue();String key=row.get("idempotency_key").toString();
   if(jdbc.update("UPDATE checkout_replacement_recovery SET attempts=attempts+1,next_attempt_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 MINUTE) WHERE quote_id=? AND status='PENDING' AND next_attempt_at<=UTC_TIMESTAMP(3)",quote)!=1)continue;
   try{checkout.getObject().submit(user,quote,key);}catch(RuntimeException ignored){/* Preserve the original quote and key for reconciliation. */}
   var states=jdbc.queryForList("SELECT status FROM checkout_submission WHERE user_id=? AND idempotency_key=?",user,key);
   if(!states.isEmpty()&&Set.of("COMPLETED","FAILED").contains(states.get(0).get("status")))jdbc.update("UPDATE checkout_replacement_recovery SET status='COMPLETED' WHERE quote_id=?",quote);
  }
 }
}
