package com.mall4j.cloud.order.model;

public class CheckoutOrderOperation {
    private Long userId;
    private String operationPath;
    private String idempotencyKey;
    private String requestDigest;
    private String status;
    private String resultJson;
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getOperationPath() { return operationPath; }
    public void setOperationPath(String operationPath) { this.operationPath = operationPath; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getRequestDigest() { return requestDigest; }
    public void setRequestDigest(String requestDigest) { this.requestDigest = requestDigest; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getResultJson() { return resultJson; }
    public void setResultJson(String resultJson) { this.resultJson = resultJson; }
}
