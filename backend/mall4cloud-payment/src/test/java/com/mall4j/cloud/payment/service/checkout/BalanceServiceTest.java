package com.mall4j.cloud.payment.service.checkout;
import com.mall4j.cloud.api.auth.feign.PaymentCredentialFeignClient;
import com.mall4j.cloud.api.user.feign.MemberFeignClient;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class BalanceServiceTest {
 private FinancialTestStore db;private BalanceService balance;private PaymentCredentialFeignClient credentials;
 @BeforeEach void setup(){db=new FinancialTestStore();credentials=mock(PaymentCredentialFeignClient.class);when(credentials.configured(anyLong())).thenReturn(ServerResponseEntity.success(true));when(credentials.authorize(any())).thenReturn(ServerResponseEntity.success("proof-bound-to-intent"));when(credentials.consume(any())).thenReturn(ServerResponseEntity.success(true));balance=new BalanceService(db.jdbc,credentials,mock(MemberFeignClient.class),mock(BusinessAccess.class));ReflectionTestUtils.setField(balance,"enabled",true);db.jdbc.update("INSERT INTO morrow_balance_account(user_id,balance_fee) VALUES(1,1000)");}
 private CheckoutPaymentAttempt attempt(String group){var a=new CheckoutPaymentAttempt();a.setAttemptId(UUID.randomUUID().toString());a.setUserId(1L);a.setPaymentGroupId(group);a.setPayableFee(880L);a.setCurrency("CNY");a.setChannel("BALANCE");a.setMode("TEST");db.jdbc.update("INSERT INTO checkout_payment_fence(payment_group_id,user_id,fence_state) VALUES(?,1,'OPEN')",group);db.jdbc.update("INSERT INTO checkout_payment_attempt(attempt_id,user_id,status) VALUES(?,1,'CREATING')",a.getAttemptId());return a;}
 @Test void repeatedReserveDebitAndPartialRefundConserveMoneyAndOnlyWriteOnce(){var a=attempt("group-1");db.tx.executeWithoutResult(tx->balance.reserve(a,"Example7!"));db.tx.executeWithoutResult(tx->balance.reserve(a,"Example7!"));assertEquals(880L,db.jdbc.queryForObject("SELECT reserved_fee FROM morrow_balance_account",Long.class));assertEquals("SUCCEEDED",db.tx.execute(tx->balance.capture(a)).status());assertEquals("SUCCEEDED",db.tx.execute(tx->balance.capture(a)).status());db.tx.execute(tx->balance.refund(a,"refund-1",125,"CNY",true));db.tx.execute(tx->balance.refund(a,"refund-1",125,"CNY",true));assertEquals(245L,db.jdbc.queryForObject("SELECT balance_fee FROM morrow_balance_account",Long.class));assertEquals(0L,db.jdbc.queryForObject("SELECT reserved_fee FROM morrow_balance_account",Long.class));assertEquals(3L,db.jdbc.queryForObject("SELECT COUNT(*) FROM morrow_balance_ledger",Long.class));assertThrows(ApiV1Exception.class,()->db.tx.execute(tx->balance.refund(a,"refund-1",126,"CNY",true)));assertThrows(ApiV1Exception.class,()->db.tx.execute(tx->balance.refund(a,"refund-excess",756,"CNY",true)));}
 @Test void closeRestoresOnlyReservedMoneyAndCannotUndoConfirmedPayment(){var a=attempt("group-close");db.tx.executeWithoutResult(tx->balance.reserve(a,"Example7!"));assertEquals("CLOSED",db.tx.execute(tx->balance.close(a)).status());assertEquals("CLOSED",db.tx.execute(tx->balance.close(a)).status());assertEquals(1000L,db.jdbc.queryForObject("SELECT balance_fee FROM morrow_balance_account",Long.class));assertEquals(0L,db.jdbc.queryForObject("SELECT reserved_fee FROM morrow_balance_account",Long.class));assertEquals(1L,db.jdbc.queryForObject("SELECT COUNT(*) FROM morrow_balance_ledger WHERE type='RELEASE'",Long.class));}
 @Test void failedCredentialProofCreatesNoHoldOrMoneyMovement(){var a=attempt("group-proof");when(credentials.consume(any())).thenReturn(ServerResponseEntity.success(false));assertThrows(ApiV1Exception.class,()->db.tx.executeWithoutResult(tx->balance.reserve(a,"Example7!")));assertEquals(0L,db.jdbc.queryForObject("SELECT COUNT(*) FROM morrow_balance_hold",Long.class));assertEquals(0L,db.jdbc.queryForObject("SELECT reserved_fee FROM morrow_balance_account",Long.class));}
 @Test void concurrentPaymentGroupsCannotSpendTheSameAvailableFunds() throws Exception {
  var first=attempt("group-one");var second=attempt("group-two");var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
  try { List<Future<Boolean>> results=new ArrayList<>();for(var a:List.of(first,second))results.add(pool.submit(()->{start.await();try{db.tx.executeWithoutResult(tx->balance.reserve(a,"Example7!"));return true;}catch(ApiV1Exception rejected){return false;}}));start.countDown();int accepted=0;for(var result:results)if(result.get(15,TimeUnit.SECONDS))accepted++;assertEquals(1,accepted);assertEquals(880L,db.jdbc.queryForObject("SELECT reserved_fee FROM morrow_balance_account",Long.class));assertEquals(1L,db.jdbc.queryForObject("SELECT COUNT(*) FROM morrow_balance_hold",Long.class));}
  finally {pool.shutdownNow();}
 }
}
