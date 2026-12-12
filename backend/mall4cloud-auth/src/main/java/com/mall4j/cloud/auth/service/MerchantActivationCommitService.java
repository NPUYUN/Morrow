package com.mall4j.cloud.auth.service;
import com.mall4j.cloud.api.multishop.feign.MerchantActivationFeignClient;
import com.mall4j.cloud.api.multishop.vo.MerchantActivationContext;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service public class MerchantActivationCommitService {
 private final JdbcTemplate jdbc;private final PasswordEncoder encoder;private final MerchantActivationFeignClient shops;private final AuthAccountMapper accounts;
 public MerchantActivationCommitService(JdbcTemplate jdbc,PasswordEncoder encoder,MerchantActivationFeignClient shops,AuthAccountMapper accounts){this.jdbc=jdbc;this.encoder=encoder;this.shops=shops;this.accounts=accounts;}
 @GlobalTransactional(name="merchant-sms-activation",rollbackFor=Exception.class) @Transactional(rollbackFor=Exception.class)
 public Map<String,Object> commit(MerchantActivationContext context,String key,String digest,String password){
  var consumer=jdbc.queryForList("SELECT uid FROM auth_account WHERE user_id=? AND sys_type=0 AND status=1 FOR UPDATE",context.applicantUserId());if(consumer.isEmpty())throw ApiV1Exception.rejected("FORBIDDEN");
  var rows=jdbc.queryForList("SELECT status,proof_key,request_hmac,merchant_user_id,merchant_username,application_id FROM morrow_merchant_activation WHERE shop_id=? AND applicant_user_id=? FOR UPDATE",context.shopId(),context.applicantUserId());if(rows.isEmpty())throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");var row=rows.get(0);
  if(!Objects.equals(key,row.get("proof_key")) || !Objects.equals(digest,row.get("request_hmac")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
  if(((Number)row.get("merchant_user_id")).longValue()!=context.merchantUserId() || ((Number)row.get("application_id")).longValue()!=context.applicationId() || !Objects.equals(context.userName(),row.get("merchant_username")))throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");
  if("ACTIVE".equals(row.get("status")))return result(context);
  if(!"VERIFIED".equals(row.get("status")))throw ApiV1Exception.rejected("SMS_CODE_INVALID");
  jdbc.queryForList("SELECT uid FROM auth_account WHERE user_id=? AND sys_type=1 AND tenant_id=? FOR UPDATE",context.merchantUserId(),context.shopId());
  var account=accounts.getByUserIdAndScope(context.merchantUserId(),1,context.shopId());if(account==null || !Integer.valueOf(0).equals(account.getStatus()) || !context.userName().equals(account.getUsername()))throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");
  if(jdbc.update("UPDATE auth_account SET password=?,status=1,update_time=UTC_TIMESTAMP(3) WHERE uid=? AND status=0",encoder.encode(password),account.getUid())!=1)throw ApiV1Exception.rejected("APPLICATION_STATE_CONFLICT");
  var activated=shops.activate(context);if(activated==null || !activated.isSuccess() || !Boolean.TRUE.equals(activated.getData()))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
  jdbc.update("UPDATE morrow_merchant_activation SET status='ACTIVE',activated_at=UTC_TIMESTAMP(3),version=version+1 WHERE shop_id=? AND status='VERIFIED' AND version<2147483647",context.shopId());jdbc.update("INSERT INTO morrow_merchant_activation_audit(shop_id,actor_id,action) VALUES(?,?,'ACTIVATED')",context.shopId(),context.applicantUserId());return result(context);
 }
 private Map<String,Object> result(MerchantActivationContext context){return Map.of("shopId",Long.toString(context.shopId()),"userName",context.userName(),"activated",true,"sysType",1);}
}
