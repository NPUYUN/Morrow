package com.mall4j.cloud.auth.service;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import io.seata.spring.annotation.GlobalLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;

@Service public class MerchantActivationProofService {
 private final JdbcTemplate jdbc;private final SmsCodeService sms;
 public MerchantActivationProofService(JdbcTemplate jdbc,SmsCodeService sms){this.jdbc=jdbc;this.sms=sms;}
 /** Commits before the cross-service activation, so an unknown result retains the original proof. */
 @Transactional(rollbackFor=Exception.class) @GlobalLock(lockRetryTimes=0)
 public void verify(long user,long shop,String key,String digest,SmsCodeConsumeRequest request){
  var rows=jdbc.queryForList("SELECT status,proof_key,request_hmac FROM morrow_merchant_activation WHERE shop_id=? AND applicant_user_id=? FOR UPDATE",shop,user);if(rows.isEmpty())throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");var row=rows.get(0);
  if(Objects.equals(row.get("proof_key"),key)){if(!Objects.equals(row.get("request_hmac"),digest))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");return;}
  if("ACTIVE".equals(row.get("status")))throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");
  sms.consumeForMerchantActivation(request,digest);
  if(jdbc.update("UPDATE morrow_merchant_activation SET status='VERIFIED',proof_key=?,request_hmac=?,verified_at=UTC_TIMESTAMP(3),version=version+1 WHERE shop_id=? AND applicant_user_id=? AND status<>'ACTIVE' AND version<2147483647",key,digest,shop,user)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
  jdbc.update("INSERT INTO morrow_merchant_activation_audit(shop_id,actor_id,action) VALUES(?,?,'SMS_VERIFIED')",shop,user);
 }
}
