package com.mall4j.cloud.order.dto.app;

import java.util.List;
import java.util.Map;

public record CheckoutQuoteSnapshot(
        String quoteId,
        String submitToken,
        String addressId,
        List<String> cartItemIds,
        List<Shop> shops,
        long goodsFee,
        long discountFee,
        long pointsFee,
        long freightFee,
        long payableFee,
        List<Object> availableCoupons,
        long availablePoints,
        Map<String, String> remarksByShop,
        Map<String, Object> invoice,
        String quoteType,
        String sourcePaymentGroupId,
        List<String> sourceOrderIds,
        Long replacementPaymentDeadlineEpochMs) {

    /** Balance displays are live at quote time and do not change the selected commercial terms. */
    public boolean samePricing(CheckoutQuoteSnapshot other) {
        if (other == null) return false;
        return withoutAvailablePoints().equals(other.withoutAvailablePoints());
    }

    private CheckoutQuoteSnapshot withoutAvailablePoints() {
        return new CheckoutQuoteSnapshot(quoteId,submitToken,addressId,cartItemIds,shops,goodsFee,discountFee,pointsFee,
                freightFee,payableFee,availableCoupons,0,remarksByShop,invoice,quoteType,sourcePaymentGroupId,
                sourceOrderIds,replacementPaymentDeadlineEpochMs);
    }

    public record Shop(String shopId, String shopName, List<Item> items, long goodsFee,
                       long discountFee, long pointsFee, long freightFee, long payableFee,
                       long shopCouponFee,long platformCouponFee, FreightBasis freightBasis) {
        public Shop(String shopId,String shopName,List<Item> items,long goodsFee,long discountFee,long pointsFee,long freightFee,long payableFee,long shopCouponFee,long platformCouponFee){
            this(shopId,shopName,items,goodsFee,discountFee,pointsFee,freightFee,payableFee,shopCouponFee,platformCouponFee,null);
        }
        public Shop(String shopId,String shopName,List<Item> items,long goodsFee,long discountFee,long pointsFee,long freightFee,long payableFee){
            this(shopId,shopName,items,goodsFee,discountFee,pointsFee,freightFee,payableFee,discountFee,0,null);
        }
    }
    public record FreightBasis(int ruleVersion, String provinceId, long basisFee, Long thresholdFee, long freightFee,
                               String weightKg, String volumeM3) {
        public FreightBasis(int ruleVersion, String provinceId, long basisFee, Long thresholdFee, long freightFee) {
            this(ruleVersion, provinceId, basisFee, thresholdFee, freightFee, null, null);
        }
    }
    public record Item(String cartItemId, String spuId, String skuId, String name, String skuName,
                       String imageUrl, int count, long unitPriceFee, long itemTotalFee,
                       Integer availableStock, String priceSource,long shopCouponEligibleFee,
                       long platformCouponEligibleFee,String shopCouponInstanceId,String platformCouponInstanceId,
                       long shopCouponFee,long platformCouponFee,com.mall4j.cloud.api.product.vo.CommercialPrice commercialPrice) {
        public Item(String cartItemId,String spuId,String skuId,String name,String skuName,String imageUrl,int count,long unitPriceFee,long itemTotalFee,Integer availableStock,String priceSource,long shopCouponEligibleFee,long platformCouponEligibleFee,String shopCouponInstanceId,String platformCouponInstanceId,long shopCouponFee,long platformCouponFee){
            this(cartItemId,spuId,skuId,name,skuName,imageUrl,count,unitPriceFee,itemTotalFee,availableStock,priceSource,shopCouponEligibleFee,platformCouponEligibleFee,shopCouponInstanceId,platformCouponInstanceId,shopCouponFee,platformCouponFee,null);
        }
        public Item(String cartItemId,String spuId,String skuId,String name,String skuName,String imageUrl,int count,long unitPriceFee,long itemTotalFee,Integer availableStock,String priceSource,com.mall4j.cloud.api.product.vo.CommercialPrice commercialPrice){
            this(cartItemId,spuId,skuId,name,skuName,imageUrl,count,unitPriceFee,itemTotalFee,availableStock,priceSource,itemTotalFee,itemTotalFee,null,null,0,0,commercialPrice);
        }
        public Item(String cartItemId,String spuId,String skuId,String name,String skuName,String imageUrl,int count,
                    long unitPriceFee,long itemTotalFee,Integer availableStock,String priceSource){
            this(cartItemId,spuId,skuId,name,skuName,imageUrl,count,unitPriceFee,itemTotalFee,availableStock,priceSource,itemTotalFee,itemTotalFee,null,null,0,0);
        }
    }
}
