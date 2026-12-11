package com.mall4j.cloud.multishop.feign;
import com.mall4j.cloud.api.multishop.feign.FreightRuleFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.ShopFreightRuleService;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;
@RestController
public class FreightRuleFeignController implements FreightRuleFeignClient {
    private final ShopFreightRuleService rules;
    public FreightRuleFeignController(ShopFreightRuleService rules){this.rules=rules;}
    public ServerResponseEntity<Map<String,Object>> rule(Long shopId){
        if(shopId==null || shopId<=0)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        return ServerResponseEntity.success(rules.projection(shopId));
    }
}
