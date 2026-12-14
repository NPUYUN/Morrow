package com.mall4j.cloud.api.biz.dto;

public class FileReferenceAccessRequest {
    private Long fileId;
    private String referenceType;
    private String referenceId;
    private String contextId;
    private Integer operatorSysType;
    private Long operatorUserId;
    private Long operatorTenantId;
    public Long getFileId() { return fileId; }
    public void setFileId(Long fileId) { this.fileId = fileId; }
    public String getReferenceType() { return referenceType; }
    public void setReferenceType(String referenceType) { this.referenceType = referenceType; }
    public String getReferenceId() { return referenceId; }
    public void setReferenceId(String referenceId) { this.referenceId = referenceId; }
    public String getContextId() { return contextId; }
    public void setContextId(String value) { contextId = value; }
    public Integer getOperatorSysType() { return operatorSysType; }
    public void setOperatorSysType(Integer value) { operatorSysType = value; }
    public Long getOperatorUserId() { return operatorUserId; }
    public void setOperatorUserId(Long value) { operatorUserId = value; }
    public Long getOperatorTenantId() { return operatorTenantId; }
    public void setOperatorTenantId(Long value) { operatorTenantId = value; }
}
