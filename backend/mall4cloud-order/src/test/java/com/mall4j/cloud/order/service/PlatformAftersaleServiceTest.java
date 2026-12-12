package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopReturnAddressVO;
import com.mall4j.cloud.api.order.dto.AftersaleFileContextRequest;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.platform.ArbitrationInput;
import com.mall4j.cloud.order.mapper.*;
import com.mall4j.cloud.order.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlatformAftersaleServiceTest {
    private static final long AFTER=900,SHOP=200,USER=7,ORDER=500,ACTOR=30;
    private static final String KEY="platform-arbitration-intent-01";
    @Mock private PlatformAftersaleMapper mapper;
    @Mock private AftersaleMapper aftersales;
    @Mock private CheckoutMapper checkout;
    @Mock private ConsumerOrderQueryMapper orders;
    @Mock private MerchantAftersaleService merchant;
    @Mock private PermissionFeignClient permissions;
    @Mock private ShopDetailFeignClient shops;
    @Mock private FileReferenceFeignClient files;
    @Mock private ConsumerMessageOutbox consumerMessages;
    private PlatformAftersaleService service;
    private UserInfoInTokenBO identity;
    private AftersaleEntity after;

    @BeforeEach void setup(){
        service=new PlatformAftersaleService(mapper,aftersales,checkout,orders,merchant,permissions,shops,files,new ObjectMapper());
        org.springframework.test.util.ReflectionTestUtils.setField(service,"consumerMessages",consumerMessages);
        identity=new UserInfoInTokenBO();identity.setUserId(ACTOR);identity.setSysType(2);
        after=new AftersaleEntity();after.setAftersaleId(AFTER);after.setOrderId(ORDER);after.setUserId(USER);after.setShopId(SHOP);
        after.setStatus("PLATFORM_PENDING");after.setType("REFUND_ONLY");after.setVersion(1);after.setRefundGoodsFee(1000L);
        after.setRefundFreightFee(20L);after.setReasonCode("QUALITY");after.setDescription("售后说明");after.setFileReferenceId("af_reference");
        after.setCreateTime(Date.from(Instant.parse("2026-12-08T00:00:00Z")));after.setReviewDeadline(Date.from(Instant.parse("2026-12-10T00:00:00Z")));
        lenient().when(permissions.checkPermission(eq(ACTOR),eq(2),anyString(),eq(0),isNull(),anyInt())).thenReturn(ServerResponseEntity.success(true));
        lenient().when(mapper.getAccessible(AFTER)).thenReturn(after);lenient().when(mapper.lockAccessible(AFTER)).thenReturn(after);
        lenient().when(aftersales.lockFulfillmentGuard(ORDER)).thenReturn(ORDER);
        Order order=new Order();order.setOrderId(ORDER);order.setShopId(SHOP);order.setUserId(USER);
        lenient().when(orders.selectOwnedOrderForUpdate(ORDER,USER)).thenReturn(order);
        AftersaleItemEntity line=new AftersaleItemEntity();line.setAftersaleId(AFTER);line.setOrderItemId(501L);line.setQuantity(1);line.setRefundGoodsFee(1000L);
        lenient().when(aftersales.listMerchantItems(List.of(AFTER),SHOP)).thenReturn(List.of(line));
        lenient().when(aftersales.countReserved(AFTER,USER)).thenReturn(1);
        lenient().when(aftersales.changeStatus(eq(AFTER),eq(SHOP),eq(1),eq("PLATFORM_PENDING"),anyString(),any(),isNull(),any())).thenAnswer(call->{
            after.setStatus(call.getArgument(4));after.setVersion(2);return 1;
        });
        lenient().when(mapper.insertDecision(anyLong(),anyLong(),anyInt(),anyString(),anyString(),anyLong(),anyLong(),anyString(),anyString())).thenReturn(1);
        lenient().when(aftersales.insertEvent(any())).thenAnswer(call->{AftersaleEventEntity event=call.getArgument(0);event.setEventId(event.getAftersaleId()+1000);return 1;});
        lenient().when(checkout.completeOrderOperation(anyLong(),anyString(),anyString(),anyString())).thenReturn(1);
    }

    @Test void consumerMerchantAndShopBoundPlatformCannotUseArbitration(){
        for(int sys:List.of(0,1)){identity.setSysType(sys);assertCode("FORBIDDEN",()->service.detail(identity,"900"));}
        identity.setSysType(2);identity.setTenantId(SHOP);assertCode("FORBIDDEN",()->service.detail(identity,"900"));
        verifyNoInteractions(mapper,files,permissions);
    }
    @Test void explicitPermissionIsRecheckedBeforeReadingEvidence(){
        when(permissions.checkPermission(ACTOR,2,"/mall4cloud_order/p/aftersales/900",0,null,1)).thenReturn(ServerResponseEntity.success(false));
        assertCode("FORBIDDEN",()->service.detail(identity,"900"));verifyNoInteractions(mapper,files);
    }
    @Test void absentOrNonArbitrationCaseIsNotVisible(){
        when(mapper.getAccessible(AFTER)).thenReturn(null);assertCode("NOT_FOUND",()->service.detail(identity,"900"));
        verifyNoInteractions(files,aftersales);
    }
    @Test void pageForwardsValidatedShopStatusAndKeywordAndKeepsEmptyPageMetadata(){
        when(mapper.count("PLATFORM_PENDING",SHOP,"quality")).thenReturn(0L);
        when(mapper.page("PLATFORM_PENDING",SHOP,"quality",20L,10)).thenReturn(List.of());
        var result=service.page(identity,3,10," quality ","PLATFORM_PENDING","200");
        assertEquals(3,result.getPageNum());assertEquals(10,result.getPageSize());assertEquals(0,result.getPages());assertTrue(result.getList().isEmpty());
        verify(mapper).page("PLATFORM_PENDING",SHOP,"quality",20,10);
        assertCode("VALIDATION_FAILED",()->service.page(identity,0,10,null,null,null));
        assertCode("VALIDATION_FAILED",()->service.page(identity,1,10,null,null,"2.1"));
    }
    @Test void rejectReleasesOnlyOriginalReservationsAndWritesActorAuditUnderTheSameVersion(){
        ArbitrationInput request=input("REJECT");operation(request,"PROCESSING");when(aftersales.releaseReservations(AFTER,USER)).thenReturn(1);
        var result=service.arbitrate(identity,"900",request,KEY);assertEquals("REJECTED",result.getStatus());
        verify(aftersales).changeStatus(AFTER,SHOP,1,"PLATFORM_PENDING","REJECTED","依据证据裁定",null,null);
        verify(mapper).insertDecision(eq(AFTER),eq(ACTOR),eq(2),eq("REJECT"),eq("依据证据裁定"),eq(1000L),eq(20L),eq(KEY),anyString());
        var sequence=inOrder(aftersales,orders,mapper);sequence.verify(aftersales).insertFulfillmentGuard(ORDER);
        sequence.verify(aftersales).lockFulfillmentGuard(ORDER);sequence.verify(orders).selectOwnedOrderForUpdate(ORDER,USER);
        sequence.verify(mapper).lockAccessible(AFTER);verify(merchant,never()).createAuthorization(any(),anyLong(),anyInt());
        verify(checkout).completeOrderOperation(ACTOR,"/mall4cloud_order/p/aftersales/900/arbitrate",KEY,"{\"aftersaleId\":\"900\"}");
        verify(consumerMessages).aftersale(1900L);
    }
    @Test void refundApprovalUsesOriginalTrustedAuthorizationAndExistingOutbox(){
        ArbitrationInput request=input("APPROVE_REFUND");operation(request,"PROCESSING");
        AftersaleRefundAuthorization authorization=new AftersaleRefundAuthorization();authorization.setAuthorizationId("auth-900");authorization.setBusinessKey("aftersale:900");
        when(merchant.createAuthorization(after,SHOP,2)).thenReturn(authorization);when(aftersales.insertRefundOutbox(any())).thenReturn(1);
        var result=service.arbitrate(identity,"900",request,KEY);assertEquals("REFUNDING",result.getStatus());
        verify(aftersales).insertRefundOutbox(argThat(o->"auth-900".equals(o.getAuthorizationId())&&"aftersale:900".equals(o.getBusinessKey())));
        verify(aftersales,never()).releaseReservations(anyLong(),anyLong());
    }
    @Test void successfulReplayReadsCurrentProjectionWithoutAnotherRefundOrReservationChange(){
        ArbitrationInput request=input("APPROVE_REFUND");operation(request,"COMPLETED");after.setStatus("REFUNDING");after.setRefundAuthorizationId("auth-900");
        assertEquals("REFUNDING",service.arbitrate(identity,"900",request,KEY).getStatus());
        verify(mapper,never()).lockAccessible(anyLong());verify(merchant,never()).createAuthorization(any(),anyLong(),anyInt());
        verify(aftersales,never()).insertRefundOutbox(any());verify(checkout,never()).completeOrderOperation(anyLong(),anyString(),anyString(),anyString());
    }
    @Test void sameKeyDifferentBodyIsRejectedBeforeAnyBusinessLock(){
        ArbitrationInput request=input("REJECT");operation(request,"PROCESSING");request.setReason("修改旧请求");
        assertCode("IDEMPOTENCY_CONFLICT",()->service.arbitrate(identity,"900",request,KEY));
        verify(mapper,never()).getAccessible(anyLong());verify(aftersales,never()).lockFulfillmentGuard(anyLong());
    }
    @Test void staleVersionAndUnknownOriginalRefundCannotCreateAnotherIntent(){
        ArbitrationInput request=input("APPROVE_REFUND");operation(request,"PROCESSING");after.setVersion(2);
        assertCode("VERSION_CONFLICT",()->service.arbitrate(identity,"900",request,KEY));after.setVersion(1);after.setRefundAuthorizationId("unknown-refund");
        assertCode("AFTERSALE_STATE_CONFLICT",()->service.arbitrate(identity,"900",request,KEY));
        verify(merchant,never()).createAuthorization(any(),anyLong(),anyInt());verify(aftersales,never()).insertRefundOutbox(any());
    }
    @Test void amountsCannotRewriteTheReservedItemAllocation(){
        ArbitrationInput request=input("APPROVE_REFUND");request.setRefundGoodsFee(1001L);operation(request,"PROCESSING");
        assertCode("REFUND_EXCEEDS_PAID",()->service.arbitrate(identity,"900",request,KEY));
        request.setRefundGoodsFee(999L);operation(request,"PROCESSING");
        assertCode("VALIDATION_FAILED",()->service.arbitrate(identity,"900",request,KEY));
        verify(merchant,never()).createAuthorization(any(),anyLong(),anyInt());
    }
    @Test void returnApprovalRequiresARealShopAddressAndPersistsItsSnapshot(){
        ArbitrationInput request=input("APPROVE_RETURN");operation(request,"PROCESSING");after.setType("RETURN_REFUND");
        ShopReturnAddressVO address=new ShopReturnAddressVO();address.setAddrId(33L);address.setVersion(2);address.setShopId(SHOP);
        address.setConsignee("退货收件人");address.setMobile("13800000000");address.setAddr("退货详细地址");
        when(shops.getReturnAddressByShopId(SHOP)).thenReturn(ServerResponseEntity.success(address));
        when(aftersales.insertReturnSnapshot(eq(AFTER),anyString())).thenReturn(1);
        assertEquals("WAIT_RETURN",service.arbitrate(identity,"900",request,KEY).getStatus());
        verify(aftersales).insertReturnSnapshot(eq(AFTER),contains("退货详细地址"));verifyNoInteractions(merchant);
    }
    @Test void inspectionReadBindsRealEvidenceToAnAccessibleCaseAndNeverGrantsUpload(){
        AftersaleFileContextRequest request=new AftersaleFileContextRequest();request.setOperatorSysType(2);request.setOperatorUserId(ACTOR);
        request.setAftersaleId("900");request.setFileId("1");request.setAction("UPLOAD");
        assertCode("FORBIDDEN",()->service.authorizeInspectionRead(request));request.setAction("READ");
        AftersaleReturnEntity ret=new AftersaleReturnEntity();ret.setInspectionJson("{\"evidenceFileIds\":[\"1\"]}");
        when(aftersales.getReturnInfo(AFTER)).thenReturn(ret);assertTrue(service.authorizeInspectionRead(request));
        request.setFileId("2");assertCode("NOT_FOUND",()->service.authorizeInspectionRead(request));
        request.setOperatorTenantId(SHOP);assertCode("FORBIDDEN",()->service.authorizeInspectionRead(request));
    }
    @Test void evidenceReadChecksOwnerAndReferenceAndGetsFreshPrivateUrls(){
        AftersaleFileEntity file=new AftersaleFileEntity();file.setFileId(44L);file.setAftersaleId(AFTER);file.setUserId(USER);
        file.setReferenceId("af_reference");file.setSize(300L);file.setContentType("image/png");
        when(aftersales.listFiles(List.of(AFTER),USER)).thenReturn(List.of(file));
        when(files.signedRead(any())).thenReturn(ServerResponseEntity.success("private-url-one"),ServerResponseEntity.success("private-url-two"));
        assertEquals("private-url-one",service.detail(identity,"900").getEvidence().get(0).url());
        assertEquals("private-url-two",service.detail(identity,"900").getEvidence().get(0).url());
        file.setUserId(99L);assertCode("SERVICE_UNAVAILABLE",()->service.detail(identity,"900"));verify(files,times(2)).signedRead(any());
    }
    @Test void numericCoercionIsRejectedAndUnknownFieldsRemainVisibleForValidation() throws Exception {
        ObjectMapper json=new ObjectMapper();
        assertThrows(Exception.class,()->json.readValue("{\"refundGoodsFee\":1.5}",ArbitrationInput.class));
        assertThrows(Exception.class,()->json.readValue("{\"version\":\"1\"}",ArbitrationInput.class));
        ArbitrationInput input=json.readValue("{\"userId\":7}",ArbitrationInput.class);assertEquals(List.of("userId"),input.getUnknownFields());
    }

    private ArbitrationInput input(String decision){ArbitrationInput r=new ArbitrationInput();r.setDecision(decision);r.setReason("依据证据裁定");r.setRefundGoodsFee(1000L);r.setRefundFreightFee(20L);r.setVersion(1);return r;}
    private void operation(ArbitrationInput input,String status){
        CheckoutOrderOperation o=new CheckoutOrderOperation();o.setStatus(status);
        try{o.setRequestDigest(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((input.getVersion()+"\n"+input.getDecision()+"\n"+input.getReason()+"\n"+input.getRefundGoodsFee()+"\n"+input.getRefundFreightFee()).getBytes(StandardCharsets.UTF_8))));}
        catch(Exception e){throw new AssertionError(e);}
        when(checkout.lockOrderOperation(ACTOR,"/mall4cloud_order/p/aftersales/900/arbitrate",KEY)).thenReturn(o);
    }
    private void assertCode(String code,org.junit.jupiter.api.function.Executable action){assertEquals(code,assertThrows(ApiV1Exception.class,action).getCode());}
}
