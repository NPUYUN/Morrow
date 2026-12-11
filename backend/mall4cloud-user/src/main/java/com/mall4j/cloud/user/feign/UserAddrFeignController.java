package com.mall4j.cloud.user.feign;

import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.user.service.UserAddrService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户地址feign连接
 * @author FrozenWatermelon
 * @date 2020/12/07
 */
@RestController
public class UserAddrFeignController implements UserAddrFeignClient {

    @Autowired
    private UserAddrService userAddrService;

    @Autowired private com.mall4j.cloud.user.service.ConsumerAddressService consumerAddresses;
    @Override
    public ServerResponseEntity<java.util.Map<String,Object>> ownedSnapshot(Long userId,Long addrId) {
        if(userId==null || userId<=0 || addrId==null || addrId<=0)
            throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VALIDATION_FAILED");
        var address=consumerAddresses.list(userId).stream().filter(row->addrId.toString().equals(String.valueOf(row.get("addrId"))))
                .findFirst().orElseThrow(()->com.mall4j.cloud.common.exception.ApiV1Exception.rejected("NOT_FOUND"));
        if(address.get("unavailableReason")!=null)
            throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("REGION_INVALID");
        return ServerResponseEntity.success(address);
    }
    @Override
    public ServerResponseEntity<java.util.List<String>> provinceIds() {
        return ServerResponseEntity.success(consumerAddresses.areas("0").stream().map(row -> row.get("areaId").toString()).toList());
    }

    @Override
    public ServerResponseEntity<UserAddrVO> getUserAddrByAddrId(Long addrId) {
        return ServerResponseEntity.success(userAddrService.getUserAddrByUserId(addrId,AuthUserContext.get().getUserId()));
    }
}
