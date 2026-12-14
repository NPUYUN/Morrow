package com.mall4j.cloud.api.multishop.dto;
import java.util.List;
public record ActivityReservationRequest(Long userId,String paymentGroupId,String sourcePaymentGroupId,List<Line> lines) {
 public record Line(Long orderItemId,Long skuId,Long activityId,Integer activityVersion,int quantity,long unitPriceFee) { }
}
