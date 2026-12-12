package com.mall4j.cloud.user.controller.app;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.user.service.PointsLedgerService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/a/points")
public class PointsController {
    private final PointsLedgerService points;
    public PointsController(PointsLedgerService points) { this.points=points; }

    private long consumerId() {
        var identity=AuthUserContext.get();
        if(identity==null || identity.getUserId()==null) throw ApiV1Exception.rejected("A00004");
        if(!Integer.valueOf(0).equals(identity.getSysType())) throw ApiV1Exception.rejected("FORBIDDEN");
        return identity.getUserId();
    }
    @GetMapping("/account") public ServerResponseEntity<Map<String,Object>> account() { return ServerResponseEntity.success(points.account(consumerId())); }
    @GetMapping("/ledger") public ServerResponseEntity<Map<String,Object>> ledger(@RequestParam(defaultValue="1") int pageNum,
            @RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String type) {
        return ServerResponseEntity.success(points.ledger(consumerId(),pageNum,pageSize,type));
    }
    @PostMapping("/sign-in") public ServerResponseEntity<Map<String,Object>> signIn(@RequestHeader("Idempotency-Key") String key) {
        return ServerResponseEntity.success(points.signIn(consumerId(),key));
    }

}
