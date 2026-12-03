package com.mall4j.cloud.api.biz.dto;

import java.util.List;

/** Internal-only verified-file claim/release request. */
public class FileReferenceRequest {
    private List<Long> fileIds;
    private String scene;
    private String referenceType;
    private String referenceId;
    private Integer ownerSysType;
    private Long ownerUserId;
    private Long tenantId;
    private String contextId;
    private Integer operatorSysType;
    private Long operatorUserId;
    private Long operatorTenantId;
    public List<Long> getFileIds() { return fileIds; }
    public void setFileIds(List<Long> fileIds) { this.fileIds = fileIds; }
    public String getScene() { return scene; }
    public void setScene(String scene) { this.scene = scene; }
    public String getReferenceType() { return referenceType; }
    public void setReferenceType(String referenceType) { this.referenceType = referenceType; }
    public String getReferenceId() { return referenceId; }
    public void setReferenceId(String referenceId) { this.referenceId = referenceId; }
    public Integer getOwnerSysType() { return ownerSysType; }
    public void setOwnerSysType(Integer ownerSysType) { this.ownerSysType = ownerSysType; }
    public Long getOwnerUserId() { return ownerUserId; }
    public void setOwnerUserId(Long ownerUserId) { this.ownerUserId = ownerUserId; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getContextId() { return contextId; }
    public void setContextId(String value) { contextId = value; }
    public Integer getOperatorSysType() { return operatorSysType; }
    public void setOperatorSysType(Integer value) { operatorSysType = value; }
    public Long getOperatorUserId() { return operatorUserId; }
    public void setOperatorUserId(Long value) { operatorUserId = value; }
    public Long getOperatorTenantId() { return operatorTenantId; }
    public void setOperatorTenantId(Long value) { operatorTenantId = value; }
}
