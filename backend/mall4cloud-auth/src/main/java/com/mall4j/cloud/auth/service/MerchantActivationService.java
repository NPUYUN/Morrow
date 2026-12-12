package com.mall4j.cloud.auth.service;

import com.fasterxml.jackson.databind.*;
import com.mall4j.cloud.api.auth.dto.MerchantProvisionRequest;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.multishop.feign.MerchantActivationFeignClient;
import com.mall4j.cloud.auth.dto.SmsCodeConsumeRequest;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.auth.model.AuthAccount;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import io.seata.spring.annotation.GlobalLock;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@Service public class MerchantActivationService {
 private final JdbcTemplate jdbc;private final AuthAccountMapper accounts;private final SegmentFeignClient leaf;private final PasswordEncoder encoder;private final MerchantActivationFeignClient shops;private final MerchantActivationProofService proofs;private final MerchantActivationCommitService commits;private final SmsCodeService sms;private final ObjectMapper json;
 public MerchantActivationService(JdbcTemplate jdbc,AuthAccountMapper accounts,SegmentFeignClient leaf,PasswordEncoder encoder,MerchantActivationFeignClient shops,MerchantActivationProofService proofs,MerchantActivationCommitService commits,SmsCodeService sms,ObjectMapper json){this.jdbc=jdbc;this.accounts=accounts;this.leaf=leaf;this.encoder=encoder;this.shops=shops;this.proofs=proofs;this.commits=commits;this.sms=sms;this.json=json;}
 @Transactional(rollbackFor=Exception.class) @GlobalLock(lockRetryTimes=0)
 public boolean provision(MerchantProvisionRequest request){
  if(request==null || request.applicationId()<=0 || request.applicantUserId()<=0 || request.shopId()<=0 || request.merchantUserId()<=0 || LoginCredentialPolicy.validatePrincipal(request.userName(),1)!=null)throw ApiV1Exception.rejected("VALIDATION_FAILED");
  var previous=jdbc.queryForList("SELECT * FROM morrow_merchant_activation WHERE shop_id=? FOR UPDATE",request.shopId());if(!previous.isEmpty()){var row=previous.get(0);if(((Number)row.get("application_id")).longValue()!=request.applicationId() || ((Number)row.get("applicant_user_id")).longValue()!=request.applicantUserId() || ((Number)row.get("merchant_user_id")).longValue()!=request.merchantUserId() || !Objects.equals(row.get("merchant_username"),request.userName()))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");return true;}
  var applicant=accounts.getByUserIdAndType(request.applicantUserId(),0);if(applicant==null)throw ApiV1Exception.rejected("NOT_FOUND");
  var id=leaf.getSegmentId("mall4cloud-auth-account");if(id==null || !id.isSuccess() || id.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
  var account=new AuthAccount();account.setUid(id.getData());account.setUserId(request.merchantUserId());account.setTenantId(request.shopId());account.setSysType(1);account.setIsAdmin(1);account.setStatus(0);account.setUsername(request.userName());
  byte[] random=new byte[32];new java.security.SecureRandom().nextBytes(random);account.setPassword(encoder.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(random)));account.setCreateIp("127.0.0.1");
  try{accounts.save(account);jdbc.update("INSERT INTO morrow_merchant_activation(shop_id,application_id,applicant_user_id,merchant_user_id,merchant_username) VALUES(?,?,?,?,?)",request.shopId(),request.applicationId(),request.applicantUserId(),request.merchantUserId(),request.userName());}catch(DuplicateKeyException conflict){throw ApiV1Exception.rejected("RESOURCE_CONFLICT");}
  jdbc.update("INSERT INTO morrow_merchant_activation_audit(shop_id,actor_id,action) VALUES(?,?,'PROVISIONED')",request.shopId(),request.applicantUserId());return true;
 }
 public Map<String,Object> activate(JsonNode body,String key){
  long user=BusinessAccess.consumer();key(key);fields(body,Set.of("shopId","smsRequestId","smsCode","newPassword"),"shopId","smsRequestId","smsCode","newPassword");long shop=id(body,"shopId");String password=text(body,"newPassword",4,16),requestId=text(body,"smsRequestId",1,80),code=text(body,"smsCode",6,6);
  var applicant=accounts.getByUserIdAndType(user,0);if(applicant==null || !Integer.valueOf(1).equals(applicant.getStatus()))throw ApiV1Exception.rejected("FORBIDDEN");
  var context=shops.context(user,shop);if(context==null || !context.isSuccess() || context.getData()==null)throw ApiV1Exception.rejected(context!=null && "APPLICATION_STATE_CONFLICT".equals(context.getCode())?context.getCode():"SERVICE_UNAVAILABLE");
  if(context.getData().applicantUserId()!=user || context.getData().shopId()!=shop)throw ApiV1Exception.rejected("FORBIDDEN");String invalid=LoginCredentialPolicy.validateCredentials(context.getData().userName(),password,1);if(invalid!=null)throw field("newPassword",invalid);
  String digest;try{digest=sms.activationDigest(user+"|"+key+"|"+json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(json.convertValue(body,Object.class)));}catch(Exception ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
  var consume=new SmsCodeConsumeRequest();consume.setPhone(applicant.getUsername());consume.setScene("ACTIVATE_MERCHANT");consume.setRequestId(requestId);consume.setCode(code);
  proofs.verify(user,shop,key,digest,consume);return commits.commit(context.getData(),key,digest,password);
 }
}
