package com.mall4j.cloud.order.service;
import com.fasterxml.jackson.databind.*;
import com.mall4j.cloud.api.biz.dto.*;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.order.mapper.*;
import com.mall4j.cloud.order.vo.OrderShopVO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import io.seata.spring.annotation.GlobalTransactional;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;
@Service
public class OrderInvoiceService {
    private final JdbcTemplate jdbc;private final ConsumerOrderQueryMapper consumers;private final MerchantOrderQueryMapper merchants;
    private final ConsumerOrderSnapshotService snapshots;private final FileReferenceFeignClient files;private final ObjectMapper json;private final BusinessAccess access;
    public OrderInvoiceService(JdbcTemplate jdbc,ConsumerOrderQueryMapper consumers,MerchantOrderQueryMapper merchants,ConsumerOrderSnapshotService snapshots,FileReferenceFeignClient files,ObjectMapper json,BusinessAccess access){this.jdbc=jdbc;this.consumers=consumers;this.merchants=merchants;this.snapshots=snapshots;this.files=files;this.json=json;this.access=access;}
    @Transactional(readOnly=true)
    public Map<String,Object> read(long orderId){long user=BusinessAccess.consumer();var order=consumers.selectOwnedOrder(orderId,user);if(order==null)throw ApiV1Exception.rejected("NOT_FOUND");return result(order,false);}
    @Transactional(readOnly=true)
    public Map<String,Object> merchant(long orderId){var actor=access.require(1,"/m/orders/"+orderId+"/invoice",1);var order=merchants.selectOrder(orderId,actor.getTenantId());if(order==null)throw ApiV1Exception.rejected("NOT_FOUND");return result(order,true);}
    @GlobalTransactional(name="order-invoice-process",rollbackFor=Exception.class)
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> process(long orderId,JsonNode input){
        var actor=access.require(1,"/m/orders/"+orderId+"/invoice",2);
        fields(input,Set.of("decision","documentFileId","reason","version"),"decision","documentFileId","reason","version");
        String decision=text(input,"decision",1,16),reason=text(input,"reason",1,500);int expected=version(input);
        if(!Set.of("COMPLETE","REJECT").contains(decision))throw field("decision","请选择完成或驳回");
        Long file=input.get("documentFileId").isNull()?null:id(text(input,"documentFileId",1,19));
        if("REJECT".equals(decision) && file!=null)throw field("documentFileId","驳回不能附凭证");
        // Serialize even the first processing attempt on the existing order row.
        var locked=jdbc.queryForList("SELECT order_id FROM `order` WHERE order_id=? AND shop_id=? AND delete_status IN (0,2) FOR UPDATE",orderId,actor.getTenantId());if(locked.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");
        var order=merchants.selectOrder(orderId,actor.getTenantId());var application=application(order);
        if("NONE".equals(application.get("type")) || !Integer.valueOf(1).equals(order.getIsPayed()) || !Set.of(2,3,5).contains(order.getStatus()))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        String digest=hash(decision+"|"+file+"|"+reason+"|"+expected);var saved=jdbc.queryForList("SELECT * FROM order_invoice WHERE order_id=? FOR UPDATE",orderId);
        if(!saved.isEmpty()){var previous=saved.get(0);if(digest.equals(previous.get("request_digest")))return result(order,true);if(((Number)previous.get("version")).intValue()!=expected)throw ApiV1Exception.rejected("VERSION_CONFLICT");if("COMPLETED".equals(previous.get("status")))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");}
        else if(expected!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(file!=null){var request=new FileReferenceRequest();request.setFileIds(List.of(file));request.setScene("INVOICE");request.setReferenceType("ORDER_INVOICE");request.setReferenceId(Long.toString(orderId));request.setOwnerSysType(1);request.setOwnerUserId(actor.getUserId());request.setTenantId(actor.getTenantId());var claimed=files.claim(request);if(claimed==null || !claimed.isSuccess() || claimed.getData()==null || claimed.getData().size()!=1 || !"READY".equals(claimed.getData().get(0).getStatus()))throw ApiV1Exception.rejected("FILE_NOT_READY");}
        String snapshot;try{snapshot=json.writeValueAsString(application);}catch(Exception ex){throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");}
        String status="COMPLETE".equals(decision)?"COMPLETED":"REJECTED";
        if(saved.isEmpty())jdbc.update("INSERT INTO order_invoice(order_id,user_id,shop_id,application_json,status,document_file_id,reason,version,request_digest,processed_by) VALUES(?,?,?,CAST(? AS JSON),?,?,?,?,?,?)",orderId,order.getUserId(),actor.getTenantId(),snapshot,status,file,reason,expected+1,digest,actor.getUserId());
        else if(jdbc.update("UPDATE order_invoice SET status=?,document_file_id=?,reason=?,version=version+1,request_digest=?,processed_by=?,processed_at=UTC_TIMESTAMP(3) WHERE order_id=? AND shop_id=? AND version=?",status,file,reason,digest,actor.getUserId(),orderId,actor.getTenantId(),expected)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");
        jdbc.update("INSERT INTO order_invoice_audit(order_id,actor_id,shop_id,decision,reason,source_version,request_digest) VALUES(?,?,?,?,?,?,?)",orderId,actor.getUserId(),actor.getTenantId(),decision,reason,expected,digest);
        return result(order,true);
    }
    private Map<String,Object> application(com.mall4j.cloud.order.model.Order order){
        var snapshot = new OrderShopVO();
        snapshots.enrich(snapshot, order, order.getUserId());
        var invoice = snapshot.getInvoice();
        if (invoice == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return invoice;
    }
    private Map<String,Object> result(com.mall4j.cloud.order.model.Order order,boolean merchant){
        var application=application(order);var saved=jdbc.queryForList("SELECT status,document_file_id,reason,version FROM order_invoice WHERE order_id=? AND user_id=? AND shop_id=?",order.getOrderId(),order.getUserId(),order.getShopId());
        var out=new LinkedHashMap<String,Object>();out.put("invoice",application);out.put("isTest",true);out.put("documentUrl",null);out.put("reason",null);out.put("version",1);
        out.put("status","NONE".equals(application.get("type"))?"NOT_REQUESTED":"REQUESTED");
        if(!saved.isEmpty()){var row=saved.get(0);out.put("status",row.get("status"));out.put("reason",row.get("reason"));out.put("version",row.get("version"));if("COMPLETED".equals(row.get("status"))){if(row.get("document_file_id")!=null){var request=new FileReferenceAccessRequest();request.setFileId(((Number)row.get("document_file_id")).longValue());request.setReferenceType("ORDER_INVOICE");request.setReferenceId(order.getOrderId().toString());var response=files.signedRead(request);if(response==null || !response.isSuccess() || response.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");out.put("documentUrl",response.getData());}else out.put("documentUrl","/mall4cloud_order/"+(merchant?"m":"a")+"/orders/"+order.getOrderId()+"/invoice/document");}}
        return out;
    }
    public Map<String,Object> document(long orderId,boolean merchant){var record=merchant?merchant(orderId):read(orderId);if(!"COMPLETED".equals(record.get("status")))throw ApiV1Exception.rejected("NOT_FOUND");var rows=jdbc.queryForList("SELECT CAST(application_json AS CHAR) AS application,DATE_FORMAT(processed_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS processed_at FROM order_invoice WHERE order_id=? AND document_file_id IS NULL",orderId);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");return Map.of("orderId",Long.toString(orderId),"isTest",true,"title","TEST 电子凭证（不具税务效力）","invoice",record.get("invoice"),"processedAt",rows.get(0).get("processed_at").toString());}
    private String hash(String value){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);}}
}
