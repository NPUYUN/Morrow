package com.mall4j.cloud.order.service;

import io.seata.core.context.RootContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/** Durable merchant inbox facts written in the same branch transaction as their source event. */
@Service
public class MerchantMessageOutbox {
    private static final DateTimeFormatter REVIEW_DEADLINE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
            .withZone(ZoneId.of("Asia/Shanghai"));
    private static final Map<String, String> AFTERSALE_TITLES = Map.ofEntries(
            Map.entry("APPLICATION_SUBMITTED", "收到新的售后申请"),
            Map.entry("SEVEN_DAY_RETURN_AUTO_APPROVED", "七天无理由售后已自动同意"),
            Map.entry("SEVEN_DAY_POLICY_EVIDENCE_UNAVAILABLE", "售后申请等待平台核验"),
            Map.entry("APPLICATION_CANCELLED", "买家已撤销售后申请"),
            Map.entry("REVIEW_DEADLINE_EXPIRED", "售后审核时限已到"),
            Map.entry("RETURN_SHIPMENT_SUBMITTED", "买家已提交退货寄回信息"),
            Map.entry("TEST_PICKUP_BOOKED", "TEST 退货已预约取件"),
            Map.entry("TEST_PICKUP_COLLECTED", "TEST 退件已揽收"),
            Map.entry("TEST_PICKUP_IN_TRANSIT", "TEST 退件运输中"),
            Map.entry("TEST_PICKUP_DELIVERED", "TEST 退件已送达，等待验货"),
            Map.entry("MERCHANT_REJECTED", "售后申请已被商家驳回"),
            Map.entry("RETURN_APPROVED", "售后申请已同意退货退款"),
            Map.entry("RETURN_INSPECTED", "验货结果与凭证已更新"),
            Map.entry("REFUND_AUTHORIZED", "售后退款已进入处理"),
            Map.entry("REFUND_RESULT_PENDING", "售后退款结果待确认"),
            Map.entry("REFUND_RESULT_FAILED", "售后退款未完成，请查看原退款"),
            Map.entry("REFUND_SUCCEEDED", "售后退款已完成"),
            Map.entry("ZERO_RIGHTS_SETTLED", "售后处理已完成"),
            Map.entry("PAID_CANCEL_APPROVED", "已付款订单取消申请已受理"),
            Map.entry("EXCHANGE_CANCEL_APPROVED", "换货订单取消申请已受理"),
            Map.entry("CONSUMER_REQUESTED_PLATFORM", "买家已申请平台介入"));

    private final JdbcTemplate jdbc;
    private final GlobalTransactionStatusResolver global;
    private final MessageCommitWitness witness;

    public MerchantMessageOutbox(JdbcTemplate jdbc, GlobalTransactionStatusResolver global,
                                 MessageCommitWitness witness) {
        this.jdbc = jdbc;
        this.global = global;
        this.witness = witness;
    }

    @Transactional
    public void order(long orderId, String kind) {
        if (!"CANCELLED".equals(kind)) return;
        var rows = jdbc.query("SELECT shop_id,is_payed FROM `order` WHERE order_id=?",
                (rs, row) -> new OrderTarget(rs.getLong("shop_id"), rs.getInt("is_payed")), orderId);
        if (rows.size() != 1 || rows.get(0).shopId() <= 0 || rows.get(0).paid() != 1) return;
        insert("merchant-order-" + orderId + "-paid-cancelled", "ORDER", orderId,
                rows.get(0).shopId(), "PAID_CANCELLED", "已付款订单已取消，停止发货",
                "订单 " + orderId + " 已确认取消。请停止发货，并在订单详情核对退款状态。", "ORDER", orderId,
                "order-" + orderId + "-CANCELLED");
    }

    @Transactional
    public void aftersale(long eventId) {
        var rows = jdbc.query("SELECT e.aftersale_id,e.code,e.title,e.content,a.shop_id,a.review_deadline, " +
                        "(SELECT COUNT(*) FROM order_aftersale_file f WHERE f.aftersale_id=a.aftersale_id) AS evidence_count " +
                        "FROM order_aftersale_event e JOIN order_aftersale a ON a.aftersale_id=e.aftersale_id " +
                        "WHERE e.event_id=?",
                (rs, row) -> new AftersaleTarget(rs.getLong("aftersale_id"), rs.getString("code"),
                        rs.getString("title"), rs.getString("content"), rs.getLong("shop_id"),
                        rs.getObject("review_deadline", LocalDateTime.class), rs.getInt("evidence_count")), eventId);
        if (rows.size() != 1) return;
        AftersaleTarget event = rows.get(0);
        String title = AFTERSALE_TITLES.get(event.code());
        boolean submitted = "APPLICATION_SUBMITTED".equals(event.code());
        boolean approved = "SEVEN_DAY_RETURN_AUTO_APPROVED".equals(event.code());
        if (submitted && event.evidenceCount() > 0)
            title = "收到新的售后申请及凭证";
        if (title == null && event.code() != null && event.code().startsWith("PLATFORM_")) {
            title = "平台已处理售后申请";
        }
        if (title == null || event.shopId() <= 0) return;
        String content = event.content() == null || event.content().isBlank() ? event.title() : event.content();
        if (event.code() != null && event.code().startsWith("PLATFORM_") && event.title() != null) {
            content = event.title() + (event.content() == null || event.content().isBlank() ? "" : "；" + event.content());
        }
        if (submitted || approved) {
            StringBuilder context = new StringBuilder("售后单 ").append(event.aftersaleId()).append("。 ");
            if (submitted && event.reviewDeadline() != null) {
                context.append("请于 ").append(REVIEW_DEADLINE.format(event.reviewDeadline().toInstant(ZoneOffset.UTC)))
                        .append("（北京时间）前处理。 ");
            }
            if (event.evidenceCount() > 0) {
                context.append("买家提交了 ").append(event.evidenceCount()).append(" 项售后凭证。 ");
            }
            content = context.append(content).toString();
        }
        insert("merchant-aftersale-event-" + eventId, "AFTERSALE", event.aftersaleId(), event.shopId(),
                event.code(), title, content, "AFTERSALE", event.aftersaleId(),
                "aftersale-event-" + eventId);
    }

    /** Called before consumer-outbox dispatch so its still-pending row can witness a finished Seata XID. */
    public void resolveGlobalEvents() {
        for (var row : jdbc.queryForList("SELECT event_key,witness_key,global_xid FROM order_merchant_message " +
                "WHERE visibility_status='PENDING_GLOBAL' ORDER BY message_id LIMIT 100")) {
            String eventKey = row.get("event_key").toString();
            String witnessKey = row.get("witness_key").toString();
            String xid = row.get("global_xid").toString();
            String next = "PENDING_GLOBAL";
            try {
                String status = global.status(xid);
                if ("Committed".equals(status) || ("Finished".equals(status) && witness.committed(witnessKey, xid))) {
                    next = "VISIBLE";
                } else if ("Rollbacked".equals(status) || "TimeoutRollbacked".equals(status)) {
                    next = "CANCELLED";
                }
            } catch (RuntimeException unknown) {
                // A missing status or commit witness is not proof. Keep the notification hidden.
            }
            jdbc.update("UPDATE order_merchant_message SET visibility_status=? " +
                    "WHERE event_key=? AND visibility_status='PENDING_GLOBAL'", next, eventKey);
        }
    }

    private void insert(String eventKey, String scope, long sourceId, long shopId, String code,
                        String title, String content, String targetType, long targetId, String witnessKey) {
        String xid = RootContext.getXID();
        jdbc.update("INSERT IGNORE INTO order_merchant_message(event_key,scope,source_id,shop_id,event_code,title,content," +
                        "target_type,target_id,witness_key,global_xid,visibility_status) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                eventKey, scope, sourceId, shopId, code, title, content, targetType, targetId, witnessKey, xid,
                xid == null ? "VISIBLE" : "PENDING_GLOBAL");
    }

    private record OrderTarget(long shopId, int paid) { }
    private record AftersaleTarget(long aftersaleId, String code, String title, String content,
                                   long shopId, LocalDateTime reviewDeadline, int evidenceCount) { }
}
