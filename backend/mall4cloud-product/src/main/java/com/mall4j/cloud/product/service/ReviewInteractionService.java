package com.mall4j.cloud.product.service;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.product.mapper.ConsumerReviewMapper;
import com.mall4j.cloud.product.vo.consumer.ReviewPublicVO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.*;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;
@Service
public class ReviewInteractionService {
    private final JdbcTemplate jdbc;private final ConsumerReviewMapper reviews;private final ConsumerReviewService projection;private final SegmentFeignClient leaf;private final BusinessAccess access;
    public ReviewInteractionService(JdbcTemplate jdbc,ConsumerReviewMapper reviews,ConsumerReviewService projection,SegmentFeignClient leaf,BusinessAccess access){this.jdbc=jdbc;this.reviews=reviews;this.projection=projection;this.leaf=leaf;this.access=access;}
    @Transactional(rollbackFor=Exception.class,isolation=Isolation.READ_COMMITTED)
    public ReviewPublicVO like(long id,JsonNode input){
        long user=BusinessAccess.consumer();fields(input,Set.of("liked"),"liked");if(!input.path("liked").isBoolean())throw field("liked","点赞状态必须为布尔值");
        var review=reviews.getByIdForUpdate(id);if(review==null || review.getDeletedAt()!=null || !"APPROVED".equals(review.getStatus()))throw ApiV1Exception.rejected("NOT_FOUND");
        boolean exists=jdbc.queryForObject("SELECT COUNT(*) FROM consumer_review_like WHERE review_id=? AND user_id=?",Long.class,id,user)>0;
        if(input.path("liked").booleanValue() && !exists)jdbc.update("INSERT INTO consumer_review_like(review_id,user_id) VALUES(?,?)",id,user);
        else if(!input.path("liked").booleanValue() && exists)jdbc.update("DELETE FROM consumer_review_like WHERE review_id=? AND user_id=?",id,user);
        return projection.publicOne(Long.toString(id));
    }
    @Transactional(rollbackFor=Exception.class,isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> report(long id,JsonNode input,String key){
        long user=BusinessAccess.consumer();key(key);fields(input,Set.of("reason","description"),"reason","description");
        String reason=text(input,"reason",1,32),description=text(input,"description",1,500);
        if(!Set.of("SPAM","ABUSE","FALSE_CONTENT","PRIVACY","OTHER").contains(reason))throw field("reason","举报原因无效");
        String digest=hash(id+"\n"+reason+"\n"+description);
        var old=jdbc.queryForList("SELECT report_id,request_digest FROM consumer_review_report WHERE reporter_user_id=? AND idempotency_key=? FOR UPDATE",user,key);
        if(!old.isEmpty()){if(!digest.equals(old.get(0).get("request_digest")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");return Map.of("id",old.get(0).get("report_id").toString(),"version",1);}
        var review=reviews.getByIdForUpdate(id);if(review==null || review.getDeletedAt()!=null || !"APPROVED".equals(review.getStatus()))throw ApiV1Exception.rejected("NOT_FOUND");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM consumer_review_report WHERE review_id=? AND reporter_user_id=?",Long.class,id,user)>0)throw ApiV1Exception.rejected("RESOURCE_CONFLICT");
        var next=leaf.getSegmentId("mall4cloud-consumer-review");if(next==null || !next.isSuccess() || next.getData()==null || next.getData()<1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        try {jdbc.update("INSERT INTO consumer_review_report(report_id,review_id,reporter_user_id,reason,description,idempotency_key,request_digest) VALUES(?,?,?,?,?,?,?)",next.getData(),id,user,reason,description,key,digest);}
        catch(org.springframework.dao.DuplicateKeyException duplicate){throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");}
        return Map.of("id",next.getData().toString(),"version",1);
    }
    public Map<String,Object> page(int page,int size,String status,String rawId){
        access.require(2,"/p/review-reports/page",1);com.mall4j.cloud.common.util.BusinessInput.page(page,size);
        if(status!=null && !Set.of("PENDING","RESOLVED").contains(status))throw field("status","状态无效");Long id=rawId==null?null:id(rawId);
        String where=" WHERE (? IS NULL OR status=?) AND (? IS NULL OR review_id=?)";
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM consumer_review_report"+where,Long.class,status,status,id,id);
        var rows=jdbc.queryForList("SELECT CAST(report_id AS CHAR) AS reportId,CAST(review_id AS CHAR) AS reviewId,CAST(reporter_user_id AS CHAR) AS reporterUserId,reason,description,status,decision,resolution_reason AS resolutionReason,version,DATE_FORMAT(created_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS createdAt,DATE_FORMAT(resolved_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS resolvedAt FROM consumer_review_report"+where+" ORDER BY report_id DESC LIMIT ? OFFSET ?",status,status,id,id,size,(page-1)*size);
        return Map.of("list",rows,"total",total,"pageNum",page,"pageSize",size,"pages",(total+size-1)/size);
    }
    @Transactional(rollbackFor=Exception.class,isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> resolve(long id,JsonNode input){
        var actor=access.require(2,"/p/review-reports/"+id+"/resolve",2);fields(input,Set.of("decision","reason","version"),"decision","reason","version");
        String decision=text(input,"decision",1,8),reason=text(input,"reason",1,500);int version=version(input);
        if(!Set.of("KEEP","HIDE").contains(decision))throw field("decision","处理决定无效");String digest=hash(version+"\n"+decision+"\n"+reason);
        var rows=jdbc.queryForList("SELECT * FROM consumer_review_report WHERE report_id=? FOR UPDATE",id);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");var report=rows.get(0);
        if("RESOLVED".equals(report.get("status"))){if(!digest.equals(report.get("resolution_digest")))throw ApiV1Exception.rejected("VERSION_CONFLICT");return Map.of("id",Long.toString(id),"version",report.get("version"));}
        if(((Number)report.get("version")).intValue()!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        var review=reviews.getByIdForUpdate(((Number)report.get("review_id")).longValue());if(review==null)throw ApiV1Exception.rejected("NOT_FOUND");
        if("HIDE".equals(decision) && !"REJECTED".equals(review.getStatus())){
            boolean granted=Boolean.TRUE.equals(review.getRewardGranted()),eligible=granted && Boolean.TRUE.equals(review.getRewardEligible());var now=LocalDateTime.now(ZoneOffset.UTC);
            if(reviews.audit(review.getReviewId(),review.getVersion(),"REJECTED",reason,actor.getUserId(),now,eligible,granted,granted?"GRANTED":eligible?"ELIGIBLE_PENDING":"NOT_ELIGIBLE")!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
            if(reviews.insertModerationHistory(review.getReviewId(),actor.getUserId(),2,"REPORT_HIDE",review.getStatus(),"REJECTED",reason,null,null,review.getVersion()+1,eligible,granted,now)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if(jdbc.update("UPDATE consumer_review_report SET status='RESOLVED',decision=?,resolution_reason=?,resolved_by=?,resolved_at=UTC_TIMESTAMP(3),resolution_digest=?,version=version+1 WHERE report_id=? AND version=? AND status='PENDING'",decision,reason,actor.getUserId(),digest,id,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        return Map.of("id",Long.toString(id),"version",version+1);
    }
    private String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);}}
}
