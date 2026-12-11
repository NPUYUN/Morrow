package com.mall4j.cloud.platform.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.security.BusinessAccess;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.stereotype.Service;
import jakarta.annotation.PreDestroy;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@Service public class MonitoringService {
 private static final List<String> SERVICES=List.of("mall4cloud-gateway","mall4cloud-auth","mall4cloud-rbac","mall4cloud-leaf","mall4cloud-multishop","mall4cloud-platform","mall4cloud-biz","mall4cloud-product","mall4cloud-search","mall4cloud-user","mall4cloud-order","mall4cloud-payment");
 private final BusinessAccess access;private final DiscoveryClient discovery;private final FeignInsideAuthConfig inside;private final ObjectMapper json;
 private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofMillis(700)).followRedirects(HttpClient.Redirect.NEVER).build();
 private final ExecutorService pool=Executors.newFixedThreadPool(4,r->{var thread=new Thread(r,"morrow-health-probe");thread.setDaemon(true);return thread;});
 private List<Map<String,Object>> cached=List.of();private Instant fetched=Instant.EPOCH;
 public MonitoringService(BusinessAccess access,DiscoveryClient discovery,FeignInsideAuthConfig inside,ObjectMapper json){this.access=access;this.discovery=discovery;this.inside=inside;this.json=json;}
 public List<Map<String,Object>> read(){access.require(2,"/p/monitoring",1);return collect();}
 private synchronized List<Map<String,Object>> collect(){if(!cached.isEmpty() && fetched.plusSeconds(2).isAfter(Instant.now()))return cached;var requests=SERVICES.stream().map(service->CompletableFuture.supplyAsync(()->probe(service),pool)).toList();cached=requests.stream().map(CompletableFuture::join).toList();fetched=Instant.now();return cached;}
 private Map<String,Object> probe(String service){long start=System.nanoTime();String status="UNKNOWN",message="注册信息未确认";
  try{var instances=discovery.getInstances(service);if(instances==null || instances.isEmpty()){status="DOWN";message="注册中心未发现服务实例";}else{
    boolean gateway=service.equals("mall4cloud-gateway");boolean all=true;int healthy=0;
    for(var instance:instances){URI base=instance.getUri();if(!Set.of("http","https").contains(base.getScheme()) || base.getHost()==null || base.getUserInfo()!=null){all=false;continue;}
     var request=HttpRequest.newBuilder(base.resolve(gateway?"/actuator/health":"/feign/insider/health")).timeout(Duration.ofMillis(1500)).GET();if(!gateway)request.header(inside.getKey(),inside.getSecret());
     try{var response=http.send(request.build(),HttpResponse.BodyHandlers.ofString());var body=json.readTree(response.body());var facts=gateway?body:body.path("data");boolean trusted=gateway || "00000".equals(body.path("code").asText()) && service.equals(facts.path("service").asText());if(response.statusCode()==200 && trusted && "UP".equals(facts.path("status").asText()))healthy++;else all=false;}catch(Exception unavailable){all=false;}
    }
    status=healthy==instances.size() && all?"UP":healthy>0?"DEGRADED":"DOWN";message=healthy+"/"+instances.size()+" 个实例健康";
   }}catch(Exception unavailable){message="注册或健康检查暂不可用";}
  return Map.of("service",service,"status",status,"responseTimeMs",Math.min(3_600_000L,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)),"checkedAt",Instant.now().toString(),"message",message);
 }
 @PreDestroy public void close(){pool.shutdownNow();}
}
