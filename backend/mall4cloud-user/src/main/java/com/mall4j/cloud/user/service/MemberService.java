package com.mall4j.cloud.user.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.user.vo.MemberIdentity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.cache.CacheManager;
import com.mall4j.cloud.common.cache.constant.UserCacheNames;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import io.seata.spring.annotation.GlobalTransactional;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@Service
public class MemberService {
    public java.util.List<String> activeLevelIds(){return jdbc.queryForList("SELECT CAST(member_level_id AS CHAR) FROM morrow_member_level WHERE status=1 ORDER BY member_level_id",String.class);}
    private final JdbcTemplate jdbc;private final BusinessAccess access;private final AccountFeignClient auth;
    private final PointsLedgerService points;private final ObjectMapper json;
    private final CacheManager caches;
    public MemberService(JdbcTemplate jdbc,BusinessAccess access,AccountFeignClient auth,PointsLedgerService points,ObjectMapper json,CacheManager caches) {
        this.jdbc=jdbc;this.access=access;this.auth=auth;this.points=points;this.json=json;this.caches=caches;
    }
    @Transactional public void initialize(long user) {
        if(jdbc.queryForList("SELECT user_id FROM `user` WHERE user_id=? FOR UPDATE",Long.class,user).isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");
        if(jdbc.queryForList("SELECT user_id FROM morrow_member_profile WHERE user_id=?",Long.class,user).isEmpty())jdbc.update("INSERT INTO morrow_member_profile(user_id,member_level_id) VALUES(?,1)",user);
    }
    @Transactional public MemberIdentity identity(long user) {
        if(user<=0) throw field("userId","用户编号无效");initialize(user);
        return jdbc.query("SELECT m.user_id,m.member_level_id,l.name,u.status,l.status,m.version FROM morrow_member_profile m JOIN `user` u ON u.user_id=m.user_id JOIN morrow_member_level l ON l.member_level_id=m.member_level_id WHERE m.user_id=?",
                (rs,n)->new MemberIdentity(Long.toString(rs.getLong(1)),Long.toString(rs.getLong(2)),rs.getString(3),rs.getInt(4)==1 && rs.getInt(5)==1,rs.getInt(6)),user).stream().findFirst().orElseThrow(()->ApiV1Exception.rejected("NOT_FOUND"));
    }
    public List<Map<String,Object>> levels(boolean merchant) {
        access.require(merchant?1:2,merchant?"/m/member-levels":"/p/member-levels",1);
        return jdbc.query("SELECT member_level_id,name,status,version FROM morrow_member_level"+(merchant?" WHERE status=1":"")+" ORDER BY member_level_id",(rs,n)->Map.<String,Object>of("memberLevelId",Long.toString(rs.getLong(1)),"name",rs.getString(2),"status",rs.getInt(3),"version",rs.getInt(4)));
    }
    @Transactional public Map<String,Object> saveLevel(JsonNode body,boolean update) {
        var actor=access.require(2,"/p/member-levels",update?3:2);
        fields(body,Set.of("memberLevelId","name","status","version","reason"),"name","status","reason");
        String name=text(body,"name",1,30),reason=text(body,"reason",1,200);int status=(int)number(body,"status",0,1);long level=0;
        Map<String,Object> before=null;
        if(update) {
            level=id(body,"memberLevelId");int version=version(body);
            var rows=jdbc.queryForList("SELECT member_level_id,name,status,version FROM morrow_member_level WHERE member_level_id=? FOR UPDATE",level);
            if(rows.isEmpty()) throw ApiV1Exception.rejected("NOT_FOUND");before=rows.get(0);
            if(status==0 && (level==1 || jdbc.queryForObject("SELECT COUNT(*) FROM morrow_member_profile WHERE member_level_id=?",Long.class,level)>0)) throw ApiV1Exception.rejected("RESOURCE_IN_USE");
            if(jdbc.update("UPDATE morrow_member_level SET name=?,status=?,version=version+1 WHERE member_level_id=? AND version=? AND version<2147483647",name,status,level,version)!=1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        } else {
            var holder=new org.springframework.jdbc.support.GeneratedKeyHolder();
            jdbc.update(c->{var ps=c.prepareStatement("INSERT INTO morrow_member_level(name,status) VALUES(?,?)",java.sql.Statement.RETURN_GENERATED_KEYS);ps.setString(1,name);ps.setInt(2,status);return ps;},holder);
            level=Objects.requireNonNull(holder.getKey()).longValue();
        }
        var row=jdbc.queryForMap("SELECT member_level_id,name,status,version FROM morrow_member_level WHERE member_level_id=?",level);
        audit(actor.getUserId(),level,"LEVEL",before,row,reason);
        return Map.of("memberLevelId",Long.toString(level),"name",row.get("name"),"status",row.get("status"),"version",row.get("version"));
    }
    @Transactional public Map<String,Object> page(int page,int size,String keyword) {
        return page(page,size,keyword,null);
    }
    @Transactional public Map<String,Object> page(int page,int size,String keyword,Integer status) {
        access.require(2,"/p/members",1);com.mall4j.cloud.common.util.BusinessInput.page(page,size);
        if(keyword!=null && keyword.length()>100) throw field("keyword","关键词过长");
        String filter=keyword==null || keyword.isBlank()?"":" AND (u.nick_name LIKE ? OR CAST(u.user_id AS CHAR)=?)";
        List<Object> args=new ArrayList<>();if(!filter.isEmpty()){args.add("%"+keyword+"%");args.add(keyword);}
        if(status!=null){if(status!=0 && status!=1)throw field("status","状态无效");filter+=" AND u.status=?";args.add(status);}
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM `user` u WHERE u.status IN(0,1)"+filter,Long.class,args.toArray());
        args.add(size);args.add((page-1)*size);
        var ids=jdbc.queryForList("SELECT u.user_id FROM `user` u WHERE u.status IN(0,1)"+filter+" ORDER BY u.user_id DESC LIMIT ? OFFSET ?",Long.class,args.toArray());
        var list=ids.stream().map(this::projection).toList();return Map.of("list",list,"total",total,"pageNum",page,"pageSize",size,"pages",(total+size-1)/size);
    }
    @Transactional public Map<String,Object> detail(long user) { access.require(2,"/p/members",1);return projection(user); }
    @GlobalTransactional(rollbackFor=Exception.class)
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> update(long user,JsonNode body) {
        var actor=access.require(2,"/p/members/"+user,3);
        fields(body,Set.of("nickname","memberLevelId","status","reason","version"),"nickname","memberLevelId","status","reason","version");
        initialize(user);int expected=version(body),status=(int)number(body,"status",0,1);long level=id(body,"memberLevelId");
        String nickname=text(body,"nickname",1,20),reason=text(body,"reason",1,200);
        jdbc.queryForList("SELECT user_id FROM `user` WHERE user_id=? FOR UPDATE",user);
        jdbc.queryForList("SELECT user_id FROM morrow_member_profile WHERE user_id=? FOR UPDATE",user);
        var before=jdbc.queryForList("SELECT u.user_id,u.nick_name,u.status,m.member_level_id,m.version FROM `user` u JOIN morrow_member_profile m ON m.user_id=u.user_id WHERE u.user_id=?",user);
        if(before.isEmpty()) throw ApiV1Exception.rejected("NOT_FOUND");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_member_level WHERE member_level_id=? AND status=1",Long.class,level)!=1) throw field("memberLevelId","等级无效");
        if(jdbc.update("UPDATE morrow_member_profile SET member_level_id=?,version=version+1 WHERE user_id=? AND version=? AND version<2147483647",level,user,expected)!=1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        jdbc.update("UPDATE `user` SET nick_name=?,status=?,update_time=UTC_TIMESTAMP(3) WHERE user_id=?",nickname,status,user);
        jdbc.update("UPDATE consumer_profile SET version=version+1 WHERE user_id=? AND version<2147483647",user);
        if(((Number)before.get(0).get("status")).intValue()!=status) {
            AuthAccountDTO input=new AuthAccountDTO();input.setUserId(user);input.setSysType(0);input.setTenantId(null);input.setStatus(status);
            var response=auth.updateAuthAccountStatus(input);if(response==null || !response.isSuccess()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        audit(actor.getUserId(),user,"MEMBER",before.get(0),Map.of("nickname",nickname,"status",status,"memberLevelId",Long.toString(level),"version",expected+1),reason);
        evictAfterCommit(user);
        return projection(user);
    }
    private void evictAfterCommit(long user) {
        Runnable evict=()->{var cache=caches.getCache(UserCacheNames.USER_INFO);if(cache!=null)cache.evict(user);};
        if(TransactionSynchronizationManager.isSynchronizationActive())TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void afterCommit(){evict.run();}
        });else evict.run();
    }
    private Map<String,Object> projection(long user) {
        MemberIdentity member=identity(user);
        var row=jdbc.queryForMap("SELECT nick_name,status,DATE_FORMAT(create_time,'%Y-%m-%dT%H:%i:%sZ') AS joined_at FROM `user` WHERE user_id=?",user);
        var account=auth.getByUserIdAndSysType(user,0,null);if(account==null || !account.isSuccess() || account.getData()==null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        String phone=account.getData().getUsername();String masked=phone!=null && phone.matches("1[3-9][0-9]{9}")?phone.substring(0,3)+"****"+phone.substring(7):"";
        Map<String,Object> pointFacts=points.account(user);
        return Map.of("userId",Long.toString(user),"nickname",row.get("nick_name"),"maskedPhone",masked,"status",row.get("status"),"points",pointFacts,"memberLevel",member.memberLevel(),"memberLevelId",member.memberLevelId(),"joinedAt",row.get("joined_at"),"version",member.version());
    }
    private void audit(long actor,long resource,String type,Object before,Object after,String reason) {
        try { jdbc.update("INSERT INTO morrow_member_audit(actor_id,resource_id,resource_type,before_json,after_json,reason) VALUES(?,?,?,CAST(? AS JSON),CAST(? AS JSON),?)",actor,resource,type,before==null?null:json.writeValueAsString(before),json.writeValueAsString(after),reason); }
        catch(java.io.IOException ex) { throw new IllegalStateException("Cannot persist member audit",ex); }
    }
}
