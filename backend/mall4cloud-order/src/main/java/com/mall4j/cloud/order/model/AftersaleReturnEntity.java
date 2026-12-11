package com.mall4j.cloud.order.model;

import java.util.Date;

public class AftersaleReturnEntity {
    private Long aftersaleId;
    private Long pickupAppointmentId;
    public Long getPickupAppointmentId(){return pickupAppointmentId;}
    public void setPickupAppointmentId(Long value){pickupAppointmentId=value;}
    private String returnAddressJson;
    private String carrierCode;
    private String trackingNumber;
    private String shipmentMode;
    private Date submittedAt;
    private Boolean inspectionReceived;
    private Boolean inspectionResellable;
    private String inspectionJson;
    private Date inspectedAt;
    public Long getAftersaleId(){return aftersaleId;} public void setAftersaleId(Long v){aftersaleId=v;}
    public String getReturnAddressJson(){return returnAddressJson;} public void setReturnAddressJson(String v){returnAddressJson=v;}
    public String getCarrierCode(){return carrierCode;} public void setCarrierCode(String v){carrierCode=v;}
    public String getTrackingNumber(){return trackingNumber;} public void setTrackingNumber(String v){trackingNumber=v;}
    public String getShipmentMode(){return shipmentMode;} public void setShipmentMode(String v){shipmentMode=v;}
    public Date getSubmittedAt(){return submittedAt;} public void setSubmittedAt(Date v){submittedAt=v;}
    public Boolean getInspectionReceived(){return inspectionReceived;} public void setInspectionReceived(Boolean v){inspectionReceived=v;}
    public Boolean getInspectionResellable(){return inspectionResellable;} public void setInspectionResellable(Boolean v){inspectionResellable=v;}
    public String getInspectionJson(){return inspectionJson;} public void setInspectionJson(String v){inspectionJson=v;}
    public Date getInspectedAt(){return inspectedAt;} public void setInspectedAt(Date v){inspectedAt=v;}
}
