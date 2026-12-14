package com.mall4j.cloud.payment.service.checkout;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class ConfiguredTestPaymentAdapterTest {
 private FinancialTestStore db;private PersistentTestChannelService store;private ConfiguredTestPaymentAdapter adapter;private CheckoutPaymentAttempt attempt;
 @BeforeEach void setup(){db=new FinancialTestStore();store=provider();adapter=new ConfiguredTestPaymentAdapter(store,mock(BalanceService.class));attempt=new CheckoutPaymentAttempt();attempt.setAttemptId(UUID.randomUUID().toString());attempt.setUserId(1L);attempt.setPaymentGroupId("group-1");attempt.setChannel("ALIPAY");attempt.setMode("TEST");attempt.setCurrency("CNY");attempt.setPayableFee(880L);attempt.setPaidFee(880L);}
 private PersistentTestChannelService provider(){var s=new PersistentTestChannelService(db.jdbc);ReflectionTestUtils.setField(s,"adapter","test");ReflectionTestUtils.setField(s,"controlEnabled",true);return s;}
 private void decide(String outcome,int version,String key){db.tx.executeWithoutResult(tx->store.paymentControl(1,attempt.getAttemptId(),new ObjectMapper().valueToTree(java.util.Map.of("outcome",outcome,"version",version)),key));}
 @Test void restartRetainsOriginalPaymentAndDuplicateCallbackDoesNotRewriteMoney(){
  assertEquals("PENDING",db.tx.execute(tx->adapter.create(attempt)).status());decide("SUCCEEDED",1,"pay_event_00000001");decide("SUCCEEDED",1,"pay_event_00000001");
  var restarted=provider();var paid=db.tx.execute(tx->restarted.query(attempt));assertEquals("SUCCEEDED",paid.status());assertEquals(880L,paid.amount());assertEquals("CNY",paid.currency());
  assertEquals(1L,db.jdbc.queryForObject("SELECT COUNT(*) FROM morrow_test_payment_event",Long.class));assertEquals("SUCCEEDED",db.tx.execute(tx->restarted.close(attempt)).status());
 }
 @Test void unknownCannotBeClosedOrReplacedByARead(){db.tx.execute(tx->adapter.create(attempt));decide("UNKNOWN",1,"pay_event_00000002");assertEquals("UNKNOWN",db.tx.execute(tx->adapter.close(attempt)).status());assertEquals("UNKNOWN",db.tx.execute(tx->provider().query(attempt)).status());}
 @Test void refundIsAmountBoundedAndQueryNeverCreatesMissingBusiness(){
  db.tx.execute(tx->adapter.create(attempt));decide("SUCCEEDED",1,"pay_event_00000003");assertEquals("UNKNOWN",db.tx.execute(tx->adapter.queryRefund(attempt,"refund-missing",100,"CNY")).status());
  assertEquals(0L,db.jdbc.queryForObject("SELECT COUNT(*) FROM morrow_test_refund",Long.class));assertEquals("PENDING",db.tx.execute(tx->adapter.refund(attempt,"refund-1",125,"CNY")).status());
  assertThrows(ApiV1Exception.class,()->db.tx.execute(tx->adapter.refund(attempt,"refund-1",126,"CNY")));db.tx.execute(tx->adapter.refund(attempt,"refund-2",755,"CNY"));
  assertThrows(ApiV1Exception.class,()->db.tx.execute(tx->adapter.refund(attempt,"refund-3",1,"CNY")));assertEquals(880L,db.jdbc.queryForObject("SELECT SUM(amount_fee) FROM morrow_test_refund",Long.class));
 }
 @Test void ownerAndVersionAreCheckedBeforeProviderOutcomeChanges(){db.tx.execute(tx->adapter.create(attempt));var body=new ObjectMapper().valueToTree(java.util.Map.of("outcome","SUCCEEDED","version",2));assertThrows(ApiV1Exception.class,()->db.tx.execute(tx->store.paymentControl(1,attempt.getAttemptId(),body,"pay_event_00000004")));assertThrows(ApiV1Exception.class,()->db.tx.execute(tx->store.paymentState(2,attempt.getAttemptId())));assertEquals("PENDING",db.tx.execute(tx->adapter.query(attempt)).status());}
}
