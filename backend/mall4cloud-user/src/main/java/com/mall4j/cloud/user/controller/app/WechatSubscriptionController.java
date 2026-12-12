package com.mall4j.cloud.user.controller.app;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.auth.feign.WechatBindingFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.BusinessAccess;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;
@RestController
public class WechatSubscriptionController {
    private final JdbcTemplate jdbc;private final WechatBindingFeignClient auth;
    @Value("${morrow.wechat.subscription-template-ids:}") private String allowed;
    public WechatSubscriptionController(JdbcTemplate jdbc,WechatBindingFeignClient auth){this.jdbc=jdbc;this.auth=auth;}
    private List<String> templates(){return Arrays.stream(allowed.split(",")).map(String::trim).filter(v->v.matches("[A-Za-z0-9_-]{1,128}")).distinct().toList();}
    @GetMapping("/a/wechat/subscriptions/templates") public ServerResponseEntity<List<String>> templatesForUser(){BusinessAccess.consumer();return ServerResponseEntity.success(templates());}
    @PostMapping("/a/wechat/subscriptions") @Transactional(rollbackFor=Exception.class)
    public ServerResponseEntity<Void> record(@RequestBody JsonNode input){
        long user=BusinessAccess.consumer();fields(input,Set.of("templateId","decision"),"templateId","decision");String template=text(input,"templateId",1,128),decision=text(input,"decision",1,10);
        if(!Set.of("ACCEPT","REJECT","BAN").contains(decision))throw field("decision","订阅选择无效");
        if(templates().isEmpty())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");if(!templates().contains(template))throw field("templateId","模板未获服务端允许");
        Map<String,Object> binding;try{var response=auth.binding(user);if(response==null || !response.isSuccess() || response.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");binding=response.getData();}catch(ApiV1Exception ex){throw ex;}catch(Exception ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        if(!Boolean.TRUE.equals(binding.get("bound")))throw ApiV1Exception.rejected("PHONE_BIND_REQUIRED");
        String app=Objects.toString(binding.get("appId"),""),subject=Objects.toString(binding.get("subjectHash"),"");if(!app.matches("wx[A-Za-z0-9]{16}") || !subject.matches("[a-f0-9]{64}"))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        // Store the observed SDK decision, never a permanent delivery entitlement or fake provider receipt.
        jdbc.update("INSERT INTO consumer_wechat_subscription(user_id,app_id,subject_hash,template_id,decision,version) VALUES(?,?,?,?,?,1) ON DUPLICATE KEY UPDATE decision=VALUES(decision),subject_hash=VALUES(subject_hash),version=version+1,updated_at=UTC_TIMESTAMP(3)",user,app,subject,template,decision);
        jdbc.update("INSERT INTO consumer_wechat_subscription_history(user_id,app_id,template_id,decision) VALUES(?,?,?,?)",user,app,template,decision);
        return ServerResponseEntity.success();
    }
}
