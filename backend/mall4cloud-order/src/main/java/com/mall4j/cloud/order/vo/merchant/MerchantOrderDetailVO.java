package com.mall4j.cloud.order.vo.merchant;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.util.Date;
import java.util.Map;

/** Truthful detail projection; fields without authoritative sources stay absent/null and are documented. */
public class MerchantOrderDetailVO extends MerchantOrderSummaryVO {
    private Map<String,Object> fees;
    private java.util.List<com.mall4j.cloud.order.vo.app.OrderAllocationSnapshotVO> allocations=java.util.List.of();
    private Map<String,Object> invoice;private String remarks;
    public Map<String,Object> getFees(){return fees;}public void setFees(Map<String,Object> value){fees=value;}
    public java.util.List<com.mall4j.cloud.order.vo.app.OrderAllocationSnapshotVO> getAllocations(){return allocations;}public void setAllocations(java.util.List<com.mall4j.cloud.order.vo.app.OrderAllocationSnapshotVO> value){allocations=value;}
    public Map<String,Object> getInvoice(){return invoice;}public void setInvoice(Map<String,Object> value){invoice=value;}
    public String getRemarks(){return remarks;}public void setRemarks(String value){remarks=value;}
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date payTime;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date deliveryTime;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date finallyTime;
    @JsonFormat(shape = JsonFormat.Shape.STRING, timezone = "UTC")
    private Date cancelTime;
    private MerchantAddressVO orderAddr;
    private LogisticsVO logistics;
    private Map<String, String> unavailableReasons;

    public Date getPayTime() { return payTime; }
    public void setPayTime(Date payTime) { this.payTime = payTime; }
    public Date getDeliveryTime() { return deliveryTime; }
    public void setDeliveryTime(Date deliveryTime) { this.deliveryTime = deliveryTime; }
    public Date getFinallyTime() { return finallyTime; }
    public void setFinallyTime(Date finallyTime) { this.finallyTime = finallyTime; }
    public Date getCancelTime() { return cancelTime; }
    public void setCancelTime(Date cancelTime) { this.cancelTime = cancelTime; }
    public MerchantAddressVO getOrderAddr() { return orderAddr; }
    public void setOrderAddr(MerchantAddressVO orderAddr) { this.orderAddr = orderAddr; }
    public LogisticsVO getLogistics() { return logistics; }
    public void setLogistics(LogisticsVO logistics) { this.logistics = logistics; }
    public Map<String, String> getUnavailableReasons() { return unavailableReasons; }
    public void setUnavailableReasons(Map<String, String> unavailableReasons) { this.unavailableReasons = unavailableReasons; }
}
