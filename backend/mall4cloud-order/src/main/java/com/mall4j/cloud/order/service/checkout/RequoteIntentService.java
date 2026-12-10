package com.mall4j.cloud.order.service.checkout;
import com.fasterxml.jackson.databind.*;
import com.mall4j.cloud.order.dto.app.CheckoutReplacementQuoteRequest;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.vo.app.CheckoutQuoteVO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service
public class RequoteIntentService {
 private final JdbcTemplate jdbc;private final ObjectMapper json;private final CheckoutMapper checkout;private final CheckoutReplacementService replacements;private final CheckoutQuoteFactory quotes;
 public RequoteIntentService(JdbcTemplate jdbc,ObjectMapper json,CheckoutMapper checkout,CheckoutReplacementService replacements,CheckoutQuoteFactory quotes){this.jdbc=jdbc;this.json=json;this.checkout=checkout;this.replacements=replacements;this.quotes=quotes;}
 @Transactional(rollbackFor=Exception.class)
 public CheckoutQuoteVO quote(Long user,String source,CheckoutReplacementQuoteRequest request,String key,boolean strict){
  if(key==null)return replacements.replacementQuote(user,source,request,strict);
  if(!key.matches("[A-Za-z0-9_-]{16,128}"))throw new CheckoutException("VALIDATION_ERROR","重报价幂等键无效");
  String digest;try{var data=json.convertValue(request,new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String,Object>>(){});data.put("sourceGroup",source);String canonical=json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(data);digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception e){throw new CheckoutException("VALIDATION_ERROR","重报价请求无法读取");}
  jdbc.update("INSERT IGNORE INTO checkout_requote_intent(user_id,idempotency_key,request_digest) VALUES(?,?,?)",user,key,digest);
  var rows=jdbc.queryForList("SELECT request_digest,quote_id FROM checkout_requote_intent WHERE user_id=? AND idempotency_key=? FOR UPDATE",user,key);
  if(rows.size()!=1||!digest.equals(rows.get(0).get("request_digest")))throw new CheckoutException("IDEMPOTENCY_CONFLICT","幂等键已用于不同重报价请求");
  if(rows.get(0).get("quote_id")!=null){var prior=checkout.getQuote(rows.get(0).get("quote_id").toString(),user);if(prior==null)throw new CheckoutException("SERVICE_UNAVAILABLE","原重报价记录暂不可用");return quotes.toView(prior);}
  var result=replacements.replacementQuote(user,source,request,strict);
  if(jdbc.update("UPDATE checkout_requote_intent SET quote_id=? WHERE user_id=? AND idempotency_key=? AND quote_id IS NULL",result.quoteId(),user,key)!=1)throw new CheckoutException("REQUEST_IN_PROGRESS","重报价意图保存未确认");
  return result;
 }
}
