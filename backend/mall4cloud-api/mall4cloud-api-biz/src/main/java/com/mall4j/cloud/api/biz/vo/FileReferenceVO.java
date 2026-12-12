package com.mall4j.cloud.api.biz.vo;

public class FileReferenceVO {
    private Long fileId;
    private String scene;
    private String status;
    private String contentType;
    private Long size;
    /** Present only for public image scenes; private file URLs are issued through signedRead. */
    private String url;
    private String contextId;
    private Boolean privateFile;
    private String scanState;
    public Long getFileId() { return fileId; }
    public void setFileId(Long fileId) { this.fileId = fileId; }
    public String getScene() { return scene; }
    public void setScene(String scene) { this.scene = scene; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public Long getSize() { return size; }
    public void setSize(Long size) { this.size = size; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getContextId() { return contextId; }
    public void setContextId(String value) { contextId = value; }
    public Boolean getPrivateFile() { return privateFile; }
    public void setPrivateFile(Boolean value) { privateFile = value; }
    public String getScanState() { return scanState; }
    public void setScanState(String value) { scanState = value; }
}
