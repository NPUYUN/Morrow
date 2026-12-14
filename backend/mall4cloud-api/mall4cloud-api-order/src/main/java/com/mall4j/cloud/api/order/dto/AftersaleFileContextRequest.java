package com.mall4j.cloud.api.order.dto;

/** Internal file-service authorization context for a merchant aftersale inspection. */
public class AftersaleFileContextRequest {
    private String aftersaleId;
    private String fileId;
    private String action;
    private Integer operatorSysType;
    private Long operatorUserId;
    private Long operatorTenantId;

    public String getAftersaleId() { return aftersaleId; }
    public void setAftersaleId(String value) { aftersaleId = value; }
    public String getFileId() { return fileId; }
    public void setFileId(String value) { fileId = value; }
    public String getAction() { return action; }
    public void setAction(String value) { action = value; }
    public Integer getOperatorSysType() { return operatorSysType; }
    public void setOperatorSysType(Integer value) { operatorSysType = value; }
    public Long getOperatorUserId() { return operatorUserId; }
    public void setOperatorUserId(Long value) { operatorUserId = value; }
    public Long getOperatorTenantId() { return operatorTenantId; }
    public void setOperatorTenantId(Long value) { operatorTenantId = value; }
}
