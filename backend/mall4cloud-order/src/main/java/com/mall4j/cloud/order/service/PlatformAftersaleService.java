package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.dto.FileReferenceAccessRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopReturnAddressVO;
import com.mall4j.cloud.api.order.dto.AftersaleFileContextRequest;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.platform.ArbitrationInput;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.mapper.PlatformAftersaleMapper;
import com.mall4j.cloud.order.model.*;
import com.mall4j.cloud.order.vo.app.AftersalePageVO;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;

/** Platform decisions reuse the original reservations and refund authorization, never a second money path. */
@Service
public class PlatformAftersaleService {
    @org.springframework.beans.factory.annotation.Autowired private ConsumerMessageOutbox consumerMessages;
    private static final Pattern ID=Pattern.compile("^[1-9][0-9]{0,18}$");
    private static final Pattern KEY=Pattern.compile("^[A-Za-z0-9_-]{16,128}$");
    private static final long MAX_FEE=9_007_199_254_740_991L;
    private static final Set<String> STATUSES=Set.of("PENDING_REVIEW","WAIT_RETURN","RETURNING","WAIT_INSPECTION",
            "REFUNDING","COMPLETED","REJECTED","PLATFORM_PENDING","CLOSED");
    private final PlatformAftersaleMapper mapper;
    private final AftersaleMapper aftersales;
    private final CheckoutMapper checkout;
    private final ConsumerOrderQueryMapper orders;
    private final MerchantAftersaleService merchant;
    private final PermissionFeignClient permissions;
    private final ShopDetailFeignClient shops;
    private final FileReferenceFeignClient files;
    private final ObjectMapper json;

    public PlatformAftersaleService(PlatformAftersaleMapper mapper,AftersaleMapper aftersales,CheckoutMapper checkout,
            ConsumerOrderQueryMapper orders,MerchantAftersaleService merchant,PermissionFeignClient permissions,
            ShopDetailFeignClient shops,FileReferenceFeignClient files,ObjectMapper json){
        this.mapper=mapper;this.aftersales=aftersales;this.checkout=checkout;this.orders=orders;this.merchant=merchant;
        this.permissions=permissions;this.shops=shops;this.files=files;this.json=json;
    }

    @Transactional(readOnly=true)
    public AftersalePageVO page(UserInfoInTokenBO identity,Integer pageNum,Integer pageSize,String keyword,String status,String rawShopId){
        requirePlatform(identity,"/mall4cloud_order/p/aftersales/page",1);
        int page=pageNum==null?1:pageNum,size=pageSize==null?20:pageSize;
        if(page<1||page>500)throw field("pageNum","页码范围为1至500");
        if(size<1||size>100)throw field("pageSize","每页数量范围为1至100");
        if(status!=null&&!STATUSES.contains(status))throw field("status","售后状态无效");
        if(keyword!=null&&(keyword.codePointCount(0,keyword.length())>100||keyword.chars().anyMatch(Character::isISOControl)))
            throw field("keyword","关键词最多100字符且不能包含控制字符");
        String normalized=keyword==null||keyword.isBlank()?null:keyword.trim();
        Long shopId=rawShopId==null?null:parseId(rawShopId,"shopId");
        long total=mapper.count(status,shopId,normalized);
        List<AftersaleEntity> rows=mapper.page(status,shopId,normalized,(long)(page-1)*size,size);
        AftersalePageVO result=new AftersalePageVO();
        result.setList(rows==null?List.of():rows.stream().map(row->projection(row,identity)).toList());
        result.setTotal(total);result.setPages(total==0?0:(total+size-1)/size);result.setPageNum(page);result.setPageSize(size);
        return result;
    }

    @Transactional(readOnly=true)
    public AftersaleVO detail(UserInfoInTokenBO identity,String rawId){
        long id=parseId(rawId,"aftersaleId");requirePlatform(identity,detailPath(id),1);
        return projection(accessible(id),identity);
    }

    @Transactional(rollbackFor=Exception.class,isolation=Isolation.READ_COMMITTED)
    public AftersaleVO arbitrate(UserInfoInTokenBO identity,String rawId,ArbitrationInput request,String key){
        long id=parseId(rawId,"aftersaleId");String path=detailPath(id)+"/arbitrate";
        requirePlatform(identity,path,2);validate(request,key);
        String digest=digest(request.getVersion()+"\n"+request.getDecision()+"\n"+request.getReason()+"\n"
                +request.getRefundGoodsFee()+"\n"+request.getRefundFreightFee());
        CheckoutOrderOperation operation=begin(identity.getUserId(),path,key,digest);
        if("COMPLETED".equals(operation.getStatus()))return projection(accessible(id),identity);
        AftersaleEntity reference=accessible(id);
        // Keep the same fulfillment -> order -> aftersale lock order as application/shipping/refund processing.
        aftersales.insertFulfillmentGuard(reference.getOrderId());
        if(!Objects.equals(aftersales.lockFulfillmentGuard(reference.getOrderId()),reference.getOrderId()))
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        Order order=orders.selectOwnedOrderForUpdate(reference.getOrderId(),reference.getUserId());
        if(order==null||!Objects.equals(order.getShopId(),reference.getShopId()))throw ApiV1Exception.rejected("NOT_FOUND");
        AftersaleEntity after=mapper.lockAccessible(id);
        if(after==null||!Objects.equals(after.getOrderId(),reference.getOrderId())||!Objects.equals(after.getUserId(),reference.getUserId())
                ||!Objects.equals(after.getShopId(),reference.getShopId()))throw ApiV1Exception.rejected("NOT_FOUND");
        if(!Objects.equals(after.getVersion(),request.getVersion()))throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(!"PLATFORM_PENDING".equals(after.getStatus())||after.getRefundAuthorizationId()!=null||after.getRefundId()!=null)
            throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        validateFrozenAmount(after,request);
        List<AftersaleItemEntity> lines=aftersales.listMerchantItems(List.of(id),after.getShopId());
        int held=aftersales.countReserved(id,after.getUserId());
        if(lines==null||lines.isEmpty()||held!=lines.size())throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");

        String next,rejection=null,authorizationId=null,title;
        if("REJECT".equals(request.getDecision())){
            next="REJECTED";rejection=request.getReason();title="平台驳回售后申请";
            if(aftersales.releaseReservations(id,after.getUserId())!=held)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }else if("APPROVE_RETURN".equals(request.getDecision())){
            if(!"RETURN_REFUND".equals(after.getType())||aftersales.getReturnInfo(id)!=null)
                throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
            ShopReturnAddressVO address=returnAddress(after.getShopId());
            AftersaleVO.ReturnAddress snapshot=new AftersaleVO.ReturnAddress(Long.toString(address.getAddrId()),address.getVersion(),
                    address.getConsignee(),address.getMobile(),address.getProvinceId(),address.getCityId(),address.getAreaId(),
                    address.getProvince(),address.getCity(),address.getArea(),address.getAddr(),0,address.getPostCode(),null);
            if(aftersales.insertReturnSnapshot(id,stringify(snapshot))!=1)throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
            next="WAIT_RETURN";title="平台裁定同意退货";
        }else{
            // createAuthorization validates paid source snapshots, held money, shipment/inspection and original attempt.
            AftersaleRefundAuthorization authorization=merchant.createAuthorization(after,after.getShopId(),request.getVersion()+1);
            if(authorization==null||authorization.getAuthorizationId()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            authorizationId=authorization.getAuthorizationId();next="REFUNDING";title="平台裁定同意退款";
            AftersaleRefundOutbox outbox=new AftersaleRefundOutbox();outbox.setAuthorizationId(authorizationId);
            outbox.setBusinessKey(authorization.getBusinessKey());
            if(aftersales.insertRefundOutbox(outbox)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if(aftersales.changeStatus(id,after.getShopId(),request.getVersion(),"PLATFORM_PENDING",next,rejection,null,authorizationId)!=1)
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(mapper.insertDecision(id,identity.getUserId(),request.getVersion()+1,request.getDecision(),request.getReason(),
                request.getRefundGoodsFee(),request.getRefundFreightFee(),key,digest)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        AftersaleEventEntity event=new AftersaleEventEntity();event.setAftersaleId(id);event.setCode("PLATFORM_"+request.getDecision());
        event.setTitle(title);event.setContent(request.getReason());event.setActorType("PLATFORM");
        if(aftersales.insertEvent(event)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        consumerMessages.aftersale(event.getEventId());
        // Persist only a result reference. Expiring private URLs are always reauthorized on every read/replay.
        if(checkout.completeOrderOperation(identity.getUserId(),path,key,stringify(Map.of("aftersaleId",Long.toString(id))))!=1)
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return projection(accessible(id),identity);
    }

    /** Read only: platform operators never acquire inspection upload/claim rights. Called by the protected file bridge. */
    @Transactional(readOnly=true)
    public boolean authorizeInspectionRead(AftersaleFileContextRequest request){
        if(request==null||!Objects.equals(request.getOperatorSysType(),2)||!"READ".equals(request.getAction())
                ||request.getOperatorUserId()==null||request.getOperatorUserId()<=0
                ||request.getOperatorTenantId()!=null&&request.getOperatorTenantId()!=0)
            throw ApiV1Exception.rejected("FORBIDDEN");
        long id=parseId(request.getAftersaleId(),"aftersaleId"),fileId=parseId(request.getFileId(),"fileId");
        UserInfoInTokenBO identity=new UserInfoInTokenBO();identity.setSysType(2);identity.setUserId(request.getOperatorUserId());
        requirePlatform(identity,detailPath(id),1);
        accessible(id);
        AftersaleReturnEntity row=aftersales.getReturnInfo(id);
        if(row!=null&&inspectionIds(row).contains(Long.toString(fileId)))return true;
        throw ApiV1Exception.rejected("NOT_FOUND");
    }

    private AftersaleEntity accessible(long id){
        AftersaleEntity row=mapper.getAccessible(id);if(row==null)throw ApiV1Exception.rejected("NOT_FOUND");return row;
    }
    private AftersaleVO projection(AftersaleEntity a,UserInfoInTokenBO identity){
        long id=a.getAftersaleId();AftersaleVO vo=new AftersaleVO();
        vo.setAftersaleId(Long.toString(id));vo.setOrderId(Long.toString(a.getOrderId()));vo.setShopId(Long.toString(a.getShopId()));
        vo.setStatus(a.getStatus());vo.setType(a.getType());
        List<AftersaleItemEntity> lines=aftersales.listMerchantItems(List.of(id),a.getShopId());
        vo.setItems(lines==null?List.of():lines.stream().map(line->new AftersaleVO.Line(Long.toString(line.getOrderItemId()),line.getQuantity(),line.getRefundGoodsFee())).toList());
        vo.setRefundGoodsFee(a.getRefundGoodsFee());vo.setRefundFreightFee(a.getRefundFreightFee());
        vo.setRefundTotalFee(Math.addExact(a.getRefundGoodsFee(),a.getRefundFreightFee()));
        vo.setReasonCode(a.getReasonCode());vo.setDescription(a.getDescription());vo.setCreatedAt(iso(a.getCreateTime()));
        vo.setReviewDeadline(iso(a.getReviewDeadline()));vo.setVersion(a.getVersion());vo.setRefundId(a.getRefundId());
        vo.setRejectionReason(a.getRejectionReason());vo.setAvailableActions(List.of());
        List<AftersaleFileEntity> evidence=aftersales.listFiles(List.of(id),a.getUserId());
        vo.setEvidence(evidence==null?List.of():evidence.stream().map(file->{
            if(!Objects.equals(file.getAftersaleId(),id)||!Objects.equals(file.getUserId(),a.getUserId())
                    ||!Objects.equals(file.getReferenceId(),a.getFileReferenceId()))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            FileReferenceAccessRequest read=new FileReferenceAccessRequest();read.setFileId(file.getFileId());
            read.setReferenceType("ORDER_AFTERSALE");read.setReferenceId(file.getReferenceId());
            return new AftersaleVO.Evidence(Long.toString(file.getFileId()),signed(read),null,file.getContentType(),file.getSize(),"READY",null);
        }).toList());
        AftersaleReturnEntity returned=aftersales.getReturnInfo(id);
        try{vo.setReturnAddress(returned==null||returned.getReturnAddressJson()==null?null:json.readValue(returned.getReturnAddressJson(),AftersaleVO.ReturnAddress.class));}
        catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        vo.setReturnInfo(returned==null||returned.getCarrierCode()==null?null:new AftersaleVO.ReturnInfo("SELF_SEND",returned.getCarrierCode(),returned.getTrackingNumber(),null));
        List<AftersaleEventEntity> events=aftersales.listEvents(List.of(id));
        vo.setTimeline(events==null?List.of():events.stream().map(e->new AftersaleVO.TimelineEvent(iso(e.getCreateTime()),e.getCode(),e.getTitle(),e.getContent(),e.getActorType())).toList());
        vo.setInspectionEvidence(inspectionEvidence(returned,id,identity));return vo;
    }
    private List<AftersaleVO.Evidence> inspectionEvidence(AftersaleReturnEntity row,long afterId,UserInfoInTokenBO identity){
        List<String> ids=inspectionIds(row);if(ids.isEmpty())return List.of();
        try{
            var metadata=json.readTree(row.getInspectionJson()).path("evidenceMetadata");
            Map<String,com.fasterxml.jackson.databind.JsonNode> byId=new HashMap<>();
            if(!metadata.isArray())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            for(var item:metadata)if(!item.path("fileId").isTextual()||byId.put(item.path("fileId").asText(),item)!=null)
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if(!byId.keySet().equals(new HashSet<>(ids)))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            List<AftersaleVO.Evidence> result=new ArrayList<>();
            for(String id:ids){var item=byId.get(id);if(!item.path("contentType").isTextual()||!item.path("size").canConvertToLong()||item.path("size").asLong()<=0)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                FileReferenceAccessRequest read=new FileReferenceAccessRequest();read.setFileId(Long.parseLong(id));
                read.setReferenceType("ORDER_AFTERSALE_INSPECTION");read.setReferenceId(Long.toString(afterId));read.setContextId(Long.toString(afterId));
                read.setOperatorSysType(2);read.setOperatorUserId(identity.getUserId());
                result.add(new AftersaleVO.Evidence(id,signed(read),null,item.path("contentType").asText(),item.path("size").asLong(),"READY",null));
            }return List.copyOf(result);
        }catch(ApiV1Exception e){throw e;}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    }
    private List<String> inspectionIds(AftersaleReturnEntity row){
        if(row==null||row.getInspectionJson()==null)return List.of();
        try{var ids=json.readTree(row.getInspectionJson()).path("evidenceFileIds");
            if(!ids.isArray()||ids.size()>9)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            List<String> values=new ArrayList<>();for(var id:ids){if(!id.isTextual())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");parseId(id.asText(),"fileId");values.add(id.asText());}
            if(values.stream().distinct().count()!=values.size())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return List.copyOf(values);
        }catch(ApiV1Exception e){throw e;}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    }
    private String signed(FileReferenceAccessRequest read){
        try{ServerResponseEntity<String> response=files.signedRead(read);
            if(response==null||!response.isSuccess()||response.getData()==null||response.getData().isBlank())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            return response.getData();
        }catch(ApiV1Exception e){throw e;}catch(RuntimeException e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    }
    private ShopReturnAddressVO returnAddress(long shop){
        try{var response=shops.getReturnAddressByShopId(shop);ShopReturnAddressVO a=response==null||!response.isSuccess()?null:response.getData();
            if(a==null||!Objects.equals(a.getShopId(),shop)||a.getAddrId()==null||a.getAddrId()<=0||a.getVersion()==null
                    ||a.getConsignee()==null||a.getConsignee().isBlank()||a.getMobile()==null||a.getMobile().isBlank()
                    ||a.getAddr()==null||a.getAddr().isBlank())throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");return a;
        }catch(ApiV1Exception e){throw e;}catch(RuntimeException e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
    }
    private void requirePlatform(UserInfoInTokenBO identity,String path,int method){
        if(identity==null||!Objects.equals(identity.getSysType(),2)||identity.getUserId()==null||identity.getUserId()<=0
                ||identity.getTenantId()!=null&&identity.getTenantId()!=0)throw ApiV1Exception.rejected("FORBIDDEN");
        final ServerResponseEntity<Boolean> response;
        try{response=permissions.checkPermission(identity.getUserId(),2,path,identity.getIsAdmin()==null?0:identity.getIsAdmin(),null,method);}
        catch(RuntimeException e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        if(response==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(!response.isSuccess()||!Boolean.TRUE.equals(response.getData()))throw ApiV1Exception.rejected("FORBIDDEN");
    }
    private CheckoutOrderOperation begin(long user,String path,String key,String hash){
        CheckoutOrderOperation operation=new CheckoutOrderOperation();operation.setUserId(user);operation.setOperationPath(path);
        operation.setIdempotencyKey(key);operation.setRequestDigest(hash);
        try{checkout.insertOrderOperation(operation);}catch(DuplicateKeyException ignored){/* Lock the existing request below. */}
        CheckoutOrderOperation saved=checkout.lockOrderOperation(user,path,key);
        if(saved==null||saved.getRequestDigest()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(!MessageDigest.isEqual(saved.getRequestDigest().getBytes(StandardCharsets.US_ASCII),hash.getBytes(StandardCharsets.US_ASCII)))
            throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if(!Set.of("PROCESSING","COMPLETED").contains(saved.getStatus()))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return saved;
    }
    private void validate(ArbitrationInput r,String key){
        if(key==null||!KEY.matcher(key).matches())throw field("Idempotency-Key","幂等键须为16至128位字母、数字、下划线或连字符");
        if(r==null||r.getVersion()==null||r.getVersion()<1||r.getVersion()==Integer.MAX_VALUE||r.getDecision()==null
                ||!Set.of("APPROVE_RETURN","APPROVE_REFUND","REJECT").contains(r.getDecision()))throw field("body","裁定、version必填且有效");
        if(!r.getUnknownFields().isEmpty())throw field(r.getUnknownFields().get(0),"请求包含未定义字段");
        if(r.getReason()==null||r.getReason().isBlank()||r.getReason().codePointCount(0,r.getReason().length())>500
                ||r.getReason().chars().anyMatch(Character::isISOControl))throw field("reason","裁定理由为1至500字符且不能含控制字符");
        if(r.getRefundGoodsFee()==null||r.getRefundGoodsFee()<0||r.getRefundGoodsFee()>MAX_FEE
                ||r.getRefundFreightFee()==null||r.getRefundFreightFee()<0||r.getRefundFreightFee()>MAX_FEE
                ||r.getRefundGoodsFee()>MAX_FEE-r.getRefundFreightFee())throw field("refundGoodsFee","退款金额须为非负整数分且不超过安全整数范围");
    }
    private void validateFrozenAmount(AftersaleEntity after,ArbitrationInput request){
        if(after.getRefundGoodsFee()==null||after.getRefundFreightFee()==null)throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        if(request.getRefundGoodsFee()>after.getRefundGoodsFee()||request.getRefundFreightFee()>after.getRefundFreightFee())
            throw ApiV1Exception.rejected("REFUND_EXCEEDS_PAID");
        if(!Objects.equals(request.getRefundGoodsFee(),after.getRefundGoodsFee())||!Objects.equals(request.getRefundFreightFee(),after.getRefundFreightFee()))
            throw field("refundGoodsFee","裁定须沿用本次申请已占用的逐明细金额；调整金额需重新申请，不能修改原分摊");
    }
    private String stringify(Object v){try{return json.writeValueAsString(v);}catch(Exception e){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}}
    private long parseId(String raw,String field){if(raw==null||!ID.matcher(raw).matches())throw field(field,"必须为正十进制ID字符串");try{return Long.parseLong(raw);}catch(NumberFormatException e){throw field(field,"ID超出Long范围");}}
    private String detailPath(long id){return "/mall4cloud_order/p/aftersales/"+id;}
    private String iso(Date date){return date==null?null:date.toInstant().toString();}
    private String digest(String v){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private ApiV1Exception field(String name,String message){return ApiV1Exception.fieldError("VALIDATION_FAILED",name,message);}
}
