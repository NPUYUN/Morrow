package com.mall4j.cloud.common.security;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.stereotype.Component;
import java.util.Objects;

@Component
public class BusinessAccess {
    @org.springframework.beans.factory.annotation.Value("${spring.application.name}") private String applicationName;
    private final PermissionFeignClient permissions;
    public BusinessAccess(PermissionFeignClient permissions) { this.permissions=permissions; }
    public static UserInfoInTokenBO identity(int type) {
        var auth=AuthUserContext.get();
        if(auth==null || auth.getUserId()==null || auth.getUserId()<=0 || !Objects.equals(auth.getSysType(),type)
                || (type==1 && (auth.getTenantId()==null || auth.getTenantId()<=0))
                || (type==2 && auth.getTenantId()!=null && auth.getTenantId()!=0)) throw ApiV1Exception.rejected("FORBIDDEN");
        return auth;
    }
    public static long consumer() { return identity(0).getUserId(); }
    public static Long optionalConsumer() { var auth=AuthUserContext.get();return auth!=null && Objects.equals(auth.getSysType(),0)?consumer():null; }
    /** Optional details may be omitted on denial. Dependency errors must remain visible. */
    public boolean canRead(int type, String resource) {
        try {
            // The permission table also contains legacy service-local paths.
            requireResource(type, resource, 1);
            return true;
        } catch (ApiV1Exception exception) {
            if ("FORBIDDEN".equals(exception.getCode())) return false;
            throw exception;
        }
    }

    public UserInfoInTokenBO require(int type,String uri,int method) {
        String resource=uri.startsWith("/mall4cloud_")?uri:"/"+applicationName.replace('-','_')+uri;
        return requireResource(type, resource, method);
    }

    private UserInfoInTokenBO requireResource(int type, String resource, int method) {
        var auth=identity(type);
        try {
            var result=permissions.checkPermission(auth.getUserId(),type,resource,auth.getIsAdmin(),auth.getTenantId(),method);
            if(result==null || !result.isSuccess() && !"FORBIDDEN".equals(result.getCode()))
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if(!result.isSuccess() || !Boolean.TRUE.equals(result.getData())) throw ApiV1Exception.rejected("FORBIDDEN");
        } catch (ApiV1Exception exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        return auth;
    }
}
