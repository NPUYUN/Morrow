package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.product.dto.AftersaleStockRestockDTO;
import com.mall4j.cloud.api.order.feign.OrderRefundFeignClient;
import com.mall4j.cloud.api.order.vo.AftersaleRestockAuthorizationVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.mapper.AftersaleRestockMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.mapper.StockLedgerMapper;
import com.mall4j.cloud.product.model.AftersaleRestockClaim;
import com.mall4j.cloud.product.model.SkuOwner;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.model.SpuExtension;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
public class AftersaleStockRestockService {
    private static final Pattern BUSINESS=Pattern.compile("^aftersale:[1-9][0-9]{0,18}:restock:[1-9][0-9]{0,18}$");
    private final AftersaleRestockMapper claimMapper;private final SkuStockMapper stockMapper;private final SpuExtensionMapper extensionMapper;private final StockLedgerMapper ledgerMapper;
    private final OrderRefundFeignClient orderRefunds;
    public AftersaleStockRestockService(AftersaleRestockMapper claimMapper,SkuStockMapper stockMapper,SpuExtensionMapper extensionMapper,StockLedgerMapper ledgerMapper,OrderRefundFeignClient orderRefunds){this.claimMapper=claimMapper;this.stockMapper=stockMapper;this.extensionMapper=extensionMapper;this.ledgerMapper=ledgerMapper;this.orderRefunds=orderRefunds;}
    // The order outbox is already committed. Its authorization is read-only; the stock, ledger
    // and claim below form one local transaction and also work as a Seata participant if called with an XID.
    @Transactional(rollbackFor=Exception.class)
    public boolean restock(AftersaleStockRestockDTO r){
        if(r==null||r.businessId()==null||!BUSINESS.matcher(r.businessId()).matches()||r.aftersaleId()==null||r.aftersaleId()<=0
                ||r.orderItemId()==null||r.orderItemId()<=0||r.shopId()==null||r.shopId()<=0||r.skuId()==null||r.skuId()<=0
                ||r.quantity()==null||r.quantity()<1||r.reason()==null||r.reason().isBlank()||r.reason().length()>200
                ||!r.businessId().equals("aftersale:"+r.aftersaleId()+":restock:"+r.orderItemId()))
            throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","回库指令字段无效");
        requireAuthorization(r);
        SkuOwner owner=claimMapper.getSkuOwner(r.skuId());if(owner==null||!Objects.equals(owner.getSkuId(),r.skuId())
                ||owner.getSpuId()==null||owner.getSpuId()<=0||!Objects.equals(owner.getShopId(),r.shopId()))throw ApiV1Exception.rejected("NOT_FOUND");
        AftersaleRestockClaim claim=new AftersaleRestockClaim();claim.setBusinessId(r.businessId());claim.setShopId(r.shopId());claim.setSkuId(r.skuId());claim.setQuantity(r.quantity());
        // A duplicate plain INSERT has no Seata undo image. INSERT IGNORE can incorrectly
        // register the previously committed claim as a new row and remove it on global rollback.
        try { claimMapper.insertClaim(claim); }
        catch (DuplicateKeyException duplicate) { /* Lock and compare the committed business key. */ }
        AftersaleRestockClaim saved=claimMapper.lockClaim(r.businessId());
        if(saved==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(!Objects.equals(saved.getShopId(),r.shopId())||!Objects.equals(saved.getSkuId(),r.skuId())||!Objects.equals(saved.getQuantity(),r.quantity()))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if("COMPLETED".equals(saved.getStatus()))return true;if(!"PROCESSING".equals(saved.getStatus()))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        SkuStock stock=stockMapper.getBySkuIdForUpdate(r.skuId());SpuExtension extension=extensionMapper.getBySpuIdForUpdate(owner.getSpuId());
        if(stock==null||stock.getVersion()==null||stock.getVersion()<0||stock.getVersion()==Integer.MAX_VALUE
                ||stock.getActualStock()==null||stock.getStock()==null||stock.getLockStock()==null
                ||stock.getActualStock()<0||stock.getStock()<0||stock.getLockStock()<0
                ||(long)stock.getStock()+stock.getLockStock()!=stock.getActualStock()
                ||extension==null||extension.getActualStock()==null||extension.getStock()==null||extension.getLockStock()==null
                ||extension.getActualStock()<0||extension.getStock()<0||extension.getLockStock()<0
                ||(long)extension.getStock()+extension.getLockStock()!=extension.getActualStock())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        long actual=(long)stock.getActualStock()+r.quantity(),available=(long)stock.getStock()+r.quantity();
        if(actual>Integer.MAX_VALUE||available>Integer.MAX_VALUE||(long)extension.getActualStock()+r.quantity()>Integer.MAX_VALUE||(long)extension.getStock()+r.quantity()>Integer.MAX_VALUE)throw ApiV1Exception.rejected("QUANTITY_INVALID");
        if(actual<stock.getLockStock()||(long)extension.getActualStock()+r.quantity()<extension.getLockStock())throw ApiV1Exception.rejected("STOCK_BELOW_RESERVED");
        if(stockMapper.adjustInventory(r.skuId(),r.quantity(),stock.getVersion())!=1||extensionMapper.adjustInventory(owner.getSpuId(),r.quantity())!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(ledgerMapper.insertEvent(r.skuId(),r.businessId(),"REFUND_RESTOCK",r.quantity(),0,(int)actual,stock.getLockStock(),r.reason())!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(claimMapper.completeClaim(r.businessId())!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return true;
    }

    private void requireAuthorization(AftersaleStockRestockDTO request) {
        ServerResponseEntity<AftersaleRestockAuthorizationVO> response;
        try { response = orderRefunds.getRestockAuthorization(request.businessId()); }
        catch (RuntimeException unavailable) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (response == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!response.isSuccess()) {
            if ("NOT_FOUND".equals(response.getCode()) || "FORBIDDEN".equals(response.getCode())) {
                throw ApiV1Exception.rejected(response.getCode());
            }
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        AftersaleRestockAuthorizationVO authorization = response.getData();
        if (authorization == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!"APPROVED".equals(authorization.status())) throw ApiV1Exception.rejected("FORBIDDEN");
        if (!Objects.equals(authorization.businessId(), request.businessId())
                || !Objects.equals(authorization.aftersaleId(), request.aftersaleId())
                || !Objects.equals(authorization.orderItemId(), request.orderItemId())
                || !Objects.equals(authorization.shopId(), request.shopId())
                || !Objects.equals(authorization.skuId(), request.skuId())
                || !Objects.equals(authorization.quantity(), request.quantity())) {
            throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        }
    }
}
