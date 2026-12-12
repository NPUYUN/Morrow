package com.mall4j.cloud.leaf.feign;

import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Map;

/** Leaf intentionally has no token-service dependency. Protect its health read
 * with the same inside secret and socket peer policy as segment allocation. */
@RestController
public class LeafHealthController {
    private final DataSource datasource;
    private final FeignInsideAuthConfig inside;
    public LeafHealthController(DataSource datasource, FeignInsideAuthConfig inside) { this.datasource=datasource; this.inside=inside; }
    @GetMapping("/feign/insider/health")
    public ResponseEntity<ServerResponseEntity<?>> health(HttpServletRequest request) {
        String supplied=request.getHeader(inside.getKey()), expected=inside.getSecret();
        boolean trusted=supplied!=null && expected!=null && !expected.isBlank()
                && MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8),expected.getBytes(StandardCharsets.UTF_8));
        if(inside.getIps()!=null && inside.getIps().stream().anyMatch(ip->ip!=null&&!ip.isBlank()))
            trusted &= inside.getIps().stream().filter(ip->ip!=null&&!ip.isBlank()).anyMatch(ip->ip.trim().equals(request.getRemoteAddr()));
        if(!trusted) { var body=new ServerResponseEntity<Object>();body.setCode("FORBIDDEN");body.setMsg("无权执行此操作");return ResponseEntity.status(403).body(body); }
        String status="DOWN";
        try(var connection=datasource.getConnection();var statement=connection.createStatement()) {
            statement.setQueryTimeout(1);
            try(var result=statement.executeQuery("SELECT 1")) { if(result.next()&&result.getInt(1)==1)status="UP"; }
        }catch(Exception unavailable){ /* No database details or credentials escape. */ }
        return ResponseEntity.ok(ServerResponseEntity.success(Map.of("service","mall4cloud-leaf","status",status,"checkedAt",Instant.now().toString())));
    }
}
