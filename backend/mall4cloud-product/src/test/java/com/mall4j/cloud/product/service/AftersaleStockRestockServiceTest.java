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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AftersaleStockRestockServiceTest {
    private static final String BUSINESS="aftersale:900:restock:701";
    @Mock private AftersaleRestockMapper claimMapper;
    @Mock private SkuStockMapper stockMapper;
    @Mock private SpuExtensionMapper extensionMapper;
    @Mock private StockLedgerMapper ledgerMapper;
    @Mock private OrderRefundFeignClient orderRefunds;
    private AftersaleStockRestockService service;
    @BeforeEach void setup(){service=new AftersaleStockRestockService(claimMapper,stockMapper,extensionMapper,ledgerMapper,orderRefunds);}

    @Test void resellableReturnAddsActualAndAvailableStockWithoutChangingReservations(){
        var request=new AftersaleStockRestockDTO(BUSINESS,900L,701L,200L,7010L,2,"退货验收可再售回补");
        authorize(request);
        SkuOwner owner=new SkuOwner();owner.setSkuId(7010L);owner.setSpuId(70L);owner.setShopId(200L);when(claimMapper.getSkuOwner(7010L)).thenReturn(owner);
        AftersaleRestockClaim claim=new AftersaleRestockClaim();claim.setBusinessId(BUSINESS);claim.setShopId(200L);claim.setSkuId(7010L);claim.setQuantity(2);claim.setStatus("PROCESSING");when(claimMapper.lockClaim(BUSINESS)).thenReturn(claim);
        SkuStock stock=new SkuStock();stock.setSkuId(7010L);stock.setActualStock(10);stock.setLockStock(3);stock.setStock(7);stock.setVersion(4);when(stockMapper.getBySkuIdForUpdate(7010L)).thenReturn(stock);
        SpuExtension ext=new SpuExtension();ext.setActualStock(10);ext.setLockStock(3);ext.setStock(7);when(extensionMapper.getBySpuIdForUpdate(70L)).thenReturn(ext);
        when(stockMapper.adjustInventory(7010L,2,4)).thenReturn(1);when(extensionMapper.adjustInventory(70L,2)).thenReturn(1);when(ledgerMapper.insertEvent(7010L,BUSINESS,"REFUND_RESTOCK",2,0,12,3,"退货验收可再售回补")).thenReturn(1);when(claimMapper.completeClaim(BUSINESS)).thenReturn(1);

        assertTrue(service.restock(request));

        verify(stockMapper).adjustInventory(7010L,2,4);verify(extensionMapper).adjustInventory(70L,2);
        verify(ledgerMapper).insertEvent(7010L,BUSINESS,"REFUND_RESTOCK",2,0,12,3,"退货验收可再售回补");
    }

    @Test void replayOfCompletedBusinessKeyDoesNotIncreaseInventoryTwice(){
        var request=new AftersaleStockRestockDTO(BUSINESS,900L,701L,200L,7010L,2,"退货验收可再售回补");
        authorize(request);
        SkuOwner owner=new SkuOwner();owner.setSkuId(7010L);owner.setSpuId(70L);owner.setShopId(200L);when(claimMapper.getSkuOwner(7010L)).thenReturn(owner);
        AftersaleRestockClaim claim=new AftersaleRestockClaim();claim.setBusinessId(BUSINESS);claim.setShopId(200L);claim.setSkuId(7010L);claim.setQuantity(2);claim.setStatus("COMPLETED");when(claimMapper.lockClaim(BUSINESS)).thenReturn(claim);
        when(claimMapper.insertClaim(any())).thenThrow(new DuplicateKeyException("committed business key"));

        assertTrue(service.restock(request));
        verifyNoInteractions(stockMapper,extensionMapper,ledgerMapper);
    }

    @Test void businessKeyCannotBeReusedForADifferentQuantity(){
        var request=new AftersaleStockRestockDTO(BUSINESS,900L,701L,200L,7010L,3,"退货验收可再售回补");
        authorize(request);
        SkuOwner owner=new SkuOwner();owner.setSkuId(7010L);owner.setSpuId(70L);owner.setShopId(200L);when(claimMapper.getSkuOwner(7010L)).thenReturn(owner);
        AftersaleRestockClaim claim=new AftersaleRestockClaim();claim.setBusinessId(BUSINESS);claim.setShopId(200L);claim.setSkuId(7010L);claim.setQuantity(2);claim.setStatus("COMPLETED");when(claimMapper.lockClaim(BUSINESS)).thenReturn(claim);

        ApiV1Exception error=assertThrows(ApiV1Exception.class,()->service.restock(request));
        assertEquals("IDEMPOTENCY_CONFLICT",error.getCode());
        verifyNoInteractions(stockMapper,extensionMapper,ledgerMapper);
    }

    @Test void missingRefundEvidenceAndUnavailableOrderServiceCannotReachInventory(){
        var request=request();
        ServerResponseEntity<AftersaleRestockAuthorizationVO> missing=new ServerResponseEntity<>();missing.setCode("NOT_FOUND");
        when(orderRefunds.getRestockAuthorization(BUSINESS)).thenReturn(missing);
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        verifyNoInteractions(claimMapper,stockMapper,extensionMapper,ledgerMapper);

        when(orderRefunds.getRestockAuthorization(BUSINESS)).thenThrow(new IllegalStateException("order timeout"));
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        verifyNoInteractions(claimMapper,stockMapper,extensionMapper,ledgerMapper);
    }

    @Test void authenticatedCallerStillCannotForgeAuthorizedBusinessFacts(){
        var request=request();
        var facts=java.util.List.of(
                new AftersaleRestockAuthorizationVO("aftersale:901:restock:701",900L,701L,200L,7010L,2,"APPROVED"),
                new AftersaleRestockAuthorizationVO(BUSINESS,901L,701L,200L,7010L,2,"APPROVED"),
                new AftersaleRestockAuthorizationVO(BUSINESS,900L,702L,200L,7010L,2,"APPROVED"),
                new AftersaleRestockAuthorizationVO(BUSINESS,900L,701L,201L,7010L,2,"APPROVED"),
                new AftersaleRestockAuthorizationVO(BUSINESS,900L,701L,200L,7011L,2,"APPROVED"),
                new AftersaleRestockAuthorizationVO(BUSINESS,900L,701L,200L,7010L,3,"APPROVED"));
        for(var fact:facts){
            when(orderRefunds.getRestockAuthorization(BUSINESS)).thenReturn(ServerResponseEntity.success(fact));
            assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        }
        when(orderRefunds.getRestockAuthorization(BUSINESS)).thenReturn(ServerResponseEntity.success(
                new AftersaleRestockAuthorizationVO(BUSINESS,900L,701L,200L,7010L,2,"PENDING")));
        assertEquals("FORBIDDEN",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        verifyNoInteractions(claimMapper,stockMapper,extensionMapper,ledgerMapper);
    }

    @Test void forgedKeyAndWrongTenantNeverTouchStock(){
        var malformed=new AftersaleStockRestockDTO("aftersale:901:restock:701",900L,701L,200L,7010L,2,"退货回库");
        assertEquals("VALIDATION_FAILED",assertThrows(ApiV1Exception.class,()->service.restock(malformed)).getCode());
        verifyNoInteractions(orderRefunds,claimMapper,stockMapper,extensionMapper,ledgerMapper);

        var request=request();authorize(request);
        SkuOwner owner=new SkuOwner();owner.setSkuId(7010L);owner.setSpuId(70L);owner.setShopId(201L);
        when(claimMapper.getSkuOwner(7010L)).thenReturn(owner);
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        verify(claimMapper,never()).insertClaim(any());
        verifyNoInteractions(stockMapper,extensionMapper,ledgerMapper);
    }

    @Test void inventoryConflictOrLedgerFailureCannotMarkTheClaimCompleted(){
        var request=request();prepareInventory(request,10,3,7,4);
        assertEquals("VERSION_CONFLICT",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        verifyNoInteractions(ledgerMapper);
        verify(claimMapper,never()).completeClaim(anyString());
        when(stockMapper.adjustInventory(7010L,2,4)).thenReturn(1);
        when(extensionMapper.adjustInventory(70L,2)).thenReturn(1);
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        verify(claimMapper,never()).completeClaim(anyString());
    }

    @Test void overflowingStockRefusesAnyMutation(){
        var request=request();prepareInventory(request,Integer.MAX_VALUE,3,Integer.MAX_VALUE-3,4);
        assertEquals("QUANTITY_INVALID",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        verify(stockMapper,never()).adjustInventory(anyLong(),anyInt(),anyInt());
        verify(extensionMapper,never()).adjustInventory(anyLong(),anyInt());
        verifyNoInteractions(ledgerMapper);
    }

    @Test void corruptReservationTotalsAndExhaustedVersionRefuseAnyMutation(){
        var request=request();prepareInventory(request,10,3,8,4);
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        SkuStock exhausted=new SkuStock();exhausted.setActualStock(10);exhausted.setLockStock(3);
        exhausted.setStock(7);exhausted.setVersion(Integer.MAX_VALUE);
        when(stockMapper.getBySkuIdForUpdate(7010L)).thenReturn(exhausted);
        assertEquals("SERVICE_UNAVAILABLE",assertThrows(ApiV1Exception.class,()->service.restock(request)).getCode());
        verify(stockMapper,never()).adjustInventory(anyLong(),anyInt(),anyInt());
        verify(extensionMapper,never()).adjustInventory(anyLong(),anyInt());
        verifyNoInteractions(ledgerMapper);
    }

    private AftersaleStockRestockDTO request(){return new AftersaleStockRestockDTO(BUSINESS,900L,701L,200L,7010L,2,"退货验收可再售回补");}
    private void authorize(AftersaleStockRestockDTO request){
        when(orderRefunds.getRestockAuthorization(request.businessId())).thenReturn(ServerResponseEntity.success(
                new AftersaleRestockAuthorizationVO(request.businessId(),request.aftersaleId(),request.orderItemId(),
                        request.shopId(),request.skuId(),request.quantity(),"APPROVED")));
    }
    private void prepareInventory(AftersaleStockRestockDTO request,int actual,int reserved,int available,int version){
        authorize(request);
        SkuOwner owner=new SkuOwner();owner.setSkuId(7010L);owner.setSpuId(70L);owner.setShopId(200L);when(claimMapper.getSkuOwner(7010L)).thenReturn(owner);
        AftersaleRestockClaim claim=new AftersaleRestockClaim();claim.setBusinessId(BUSINESS);claim.setShopId(200L);claim.setSkuId(7010L);claim.setQuantity(2);claim.setStatus("PROCESSING");when(claimMapper.lockClaim(BUSINESS)).thenReturn(claim);
        SkuStock stock=new SkuStock();stock.setActualStock(actual);stock.setLockStock(reserved);stock.setStock(available);stock.setVersion(version);when(stockMapper.getBySkuIdForUpdate(7010L)).thenReturn(stock);
        SpuExtension ext=new SpuExtension();ext.setActualStock(actual);ext.setLockStock(reserved);ext.setStock(available);when(extensionMapper.getBySpuIdForUpdate(70L)).thenReturn(ext);
    }
}
