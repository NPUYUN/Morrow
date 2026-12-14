package com.mall4j.cloud.payment.service.checkout;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.springframework.stereotype.Component;
import java.util.Set;
/** Durable explicit TEST channels and the real wallet ledger share the original attempt machine. */
@Component
public class ConfiguredTestPaymentAdapter implements PaymentAdapter {
 private final PersistentTestChannelService test;private final BalanceService balance;
 public ConfiguredTestPaymentAdapter(PersistentTestChannelService test,BalanceService balance){this.test=test;this.balance=balance;}
 @Override public boolean enabled(){return test.enabled() || balance.enabled();}
 @Override public String mode(){return "TEST";}
 @Override public boolean supports(String channel,String mode){return "TEST".equals(mode) && ("BALANCE".equals(channel)?balance.enabled():Set.of("ALIPAY","WECHAT","PAYPAL").contains(channel) && test.enabled());}
 @Override public PaymentProviderResult create(CheckoutPaymentAttempt a){return wallet(a)?balance.capture(a):test.create(a);}
 @Override public PaymentProviderResult query(CheckoutPaymentAttempt a){return wallet(a)?balance.query(a):test.query(a);}
 @Override public PaymentProviderResult close(CheckoutPaymentAttempt a){return wallet(a)?balance.close(a):test.close(a);}
 @Override public PaymentProviderResult refund(CheckoutPaymentAttempt a,String id){return refund(a,id,a.getPayableFee(),a.getCurrency());}
 @Override public PaymentProviderResult queryRefund(CheckoutPaymentAttempt a,String id){return queryRefund(a,id,a.getPayableFee(),a.getCurrency());}
 @Override public PaymentProviderResult refund(CheckoutPaymentAttempt a,String id,long amount,String currency){return wallet(a)?balance.refund(a,id,amount,currency,true):test.refund(a,id,amount,currency,true);}
 @Override public PaymentProviderResult queryRefund(CheckoutPaymentAttempt a,String id,long amount,String currency){return wallet(a)?balance.refund(a,id,amount,currency,false):test.refund(a,id,amount,currency,false);}
 private boolean wallet(CheckoutPaymentAttempt a){return "BALANCE".equals(a.getChannel());}
}
