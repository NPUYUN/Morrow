package com.mall4j.cloud.user.service;

import com.mall4j.cloud.api.user.dto.PointsReservationLineDTO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Durable points batches and append-only ledger. All mutating operations lock the user and account rows. */
@Service
public class PointsLedgerService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Set<String> LEDGER_TYPES = Set.of("PURCHASE_REWARD", "REVIEW_REWARD", "SIGN_IN",
            "DEDUCTION", "REFUND_RETURN", "REWARD_REVERSAL", "EXPIRY", "EXCHANGE");
    private static final DateTimeFormatter UTC = DateTimeFormatter.ISO_INSTANT;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Autowired
    public PointsLedgerService(JdbcTemplate jdbc) { this(jdbc, Clock.systemUTC()); }
    PointsLedgerService(JdbcTemplate jdbc, Clock clock) { this.jdbc = jdbc; this.clock = clock; }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> account(long userId) {
        expireDue(userId);
        Instant now = clock.instant();
        Map<String, Object> account = accountRow(userId);
        List<Map<String, Object>> expiries = jdbc.queryForList("SELECT expires_at,available_points FROM morrow_points_batch " +
                "WHERE user_id=? AND available_points>0 AND expires_at>? ORDER BY expires_at,batch_id", userId, Timestamp.from(now));
        long expiring = 0;
        Instant nextExpiry = null;
        Instant remindUntil = now.plus(Duration.ofDays(3));
        for (Map<String, Object> row : expiries) {
            Instant expiry = instant(row.get("expires_at"));
            if (nextExpiry == null) nextExpiry = expiry;
            if (!expiry.isAfter(remindUntil)) expiring = Math.addExact(expiring, number(row.get("available_points")));
        }
        LocalDate today = LocalDate.now(clock.withZone(BUSINESS_ZONE));
        List<Map<String, Object>> latest = jdbc.queryForList("SELECT beijing_date,consecutive_days FROM morrow_points_sign_in " +
                "WHERE user_id=? ORDER BY beijing_date DESC LIMIT 1", userId);
        boolean signed = !latest.isEmpty() && today.equals(latest.get(0).get("beijing_date") instanceof LocalDate d
                ? d : LocalDate.parse(latest.get(0).get("beijing_date").toString()));
        LocalDate previousDate = latest.isEmpty() ? null : (latest.get(0).get("beijing_date") instanceof LocalDate d
                ? d : LocalDate.parse(latest.get(0).get("beijing_date").toString()));
        int previousDays = latest.isEmpty() ? 0 : Math.toIntExact(number(latest.get(0).get("consecutive_days")));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerBalance", number(account.get("ledger_balance")));
        result.put("availablePoints", number(account.get("available_points")));
        result.put("reservedPoints", number(account.get("reserved_points")));
        result.put("expiringPoints", expiring);
        result.put("nextExpiryAt", nextExpiry == null ? null : UTC.format(nextExpiry));
        result.put("signedToday", signed);
        result.put("consecutiveDays", signed ? previousDays : (previousDate != null && previousDate.equals(today.minusDays(1)) ? previousDays : 0));
        result.put("nextSignReward", PointsPolicy.nextReward(signed, previousDate, previousDays, today));
        result.put("exchangeRate", 100);
        result.put("maxDeductionRate", 0.5);
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> ledger(long userId, int pageNum, int pageSize, String type) {
        if (pageNum < 1 || pageNum > 500) throw field("pageNum", "必须在1到500之间");
        if (pageSize < 1 || pageSize > 100) throw field("pageSize", "必须在1到100之间");
        if (type != null && !LEDGER_TYPES.contains(type)) throw field("type", "流水类型无效");
        String filter = type == null ? "" : " AND entry_type=?";
        List<Object> args = new ArrayList<>(); args.add(userId); if (type != null) args.add(type);
        long total = Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_ledger WHERE user_id=?" + filter,
                Long.class, args.toArray()));
        args.add(pageSize); args.add((pageNum - 1) * pageSize);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT l.ledger_id,l.entry_type,l.delta,l.balance_after,l.business_key,l.batch_expires_at,l.created_at,l.remark " +
                "FROM morrow_points_ledger l WHERE l.user_id=?" + filter + " ORDER BY l.created_at DESC,l.ledger_id DESC LIMIT ? OFFSET ?", args.toArray());
        List<Map<String, Object>> entries = rows.stream().map(row -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("entryId", text(row.get("ledger_id"))); item.put("type", row.get("entry_type"));
            item.put("delta", number(row.get("delta"))); item.put("balanceAfter", number(row.get("balance_after")));
            item.put("businessId", row.get("business_key"));
            item.put("batchExpiresAt", row.get("batch_expires_at") == null ? null : UTC.format(instant(row.get("batch_expires_at"))));
            item.put("createdAt", UTC.format(instant(row.get("created_at")))); item.put("remark", row.get("remark"));
            return item;
        }).toList();
        Map<String, Object> result = new LinkedHashMap<>(); result.put("list", entries); result.put("total", total);
        result.put("pages", total == 0 ? 0 : (total + pageSize - 1) / pageSize); result.put("pageNum", pageNum); result.put("pageSize", pageSize);
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> preview(long userId, long requestedPoints, long postCouponGoodsFee) {
        if (requestedPoints < 0) throw field("points", "积分不能为负数");
        if (postCouponGoodsFee < 0) throw field("goodsFee", "商品金额不能为负数");
        expireDue(userId);
        long available = number(accountRow(userId).get("available_points"));
        long maxByGoods = PointsPolicy.maximumDeductiblePoints(postCouponGoodsFee);
        if (requestedPoints > available) throw ApiV1Exception.rejected("POINTS_INSUFFICIENT");
        if (requestedPoints > maxByGoods) throw ApiV1Exception.rejected("POINTS_LIMIT_EXCEEDED");
        Map<String,Object> result=new LinkedHashMap<>(); result.put("availablePoints", available);
        result.put("maxDeductiblePoints", Math.min(available,maxByGoods)); result.put("points",requestedPoints);
        result.put("pointsFee",requestedPoints); result.put("exchangeRate",100); return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> grant(long userId, String grantType, String businessKey, long points,
                                     String remark, Instant requestedExpiry) {
        if (!Set.of("PURCHASE_REWARD", "REVIEW_REWARD").contains(grantType)) {
            throw field("type", "积分来源类型无效");
        }
        requireBusinessKey(businessKey);
        if (points <= 0 || points > 1_000_000_000L) throw field("points", "积分必须为正整数");
        if ("REVIEW_REWARD".equals(grantType) && points != 5L) throw field("points", "主评价奖励固定为5分");
        if (remark == null || remark.length() > 500) throw field("remark", "备注长度超出范围");
        lockUser(userId); ensureAccount(userId); expireDue(userId);
        Map<String,Object> replay=ledgerByBusinessKey(businessKey);
        if (replay != null) {
            if (number(replay.get("userId")) != userId || number(replay.get("delta")) != points
                    || !grantType.equals(replay.get("type")) || !Objects.equals(replay.get("remark"),remark)
                    || requestedExpiry!=null&&!Objects.equals(Objects.toString(replay.get("batchExpiresAt"),null),UTC.format(requestedExpiry)))
                throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            return replay;
        }
        Instant expiry=requestedExpiry==null?clock.instant().plus(Duration.ofDays(365)):requestedExpiry;
        if (!expiry.isAfter(clock.instant())) throw field("expiresAt", "到期时间必须在未来");
        long batchId=insertBatch(userId,grantType,businessKey,points,expiry);
        updateAccount(userId,points,0,points);
        return insertLedger(userId,batchId,grantType,businessKey,points,remark,expiry);
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> grantReviewReward(long userId,String orderItemId,String reviewId,String businessKey) {
        long itemId=parsePositiveId(orderItemId),review=parsePositiveId(reviewId);requireBusinessKey(businessKey);
        lockUser(userId);ensureAccount(userId);
        List<Map<String,Object>> existing=jdbc.queryForList("SELECT user_id,review_id,business_key FROM morrow_points_review_reward WHERE order_item_id=? FOR UPDATE",itemId);
        if(!existing.isEmpty()) {
            Map<String,Object> row=existing.get(0);
            if(number(row.get("user_id"))!=userId||number(row.get("review_id"))!=review||!Objects.equals(row.get("business_key"),businessKey))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            Map<String,Object> replay=ledgerByBusinessKey(businessKey);if(replay==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return replay;
        }
        int inserted=jdbc.update("INSERT IGNORE INTO morrow_points_review_reward(order_item_id,user_id,review_id,business_key) VALUES(?,?,?,?)",itemId,userId,review,businessKey);
        if(inserted!=1) {
            List<Map<String,Object>> raced=jdbc.queryForList("SELECT user_id,review_id,business_key FROM morrow_points_review_reward WHERE order_item_id=? FOR UPDATE",itemId);
            if(raced.isEmpty()) {
                List<Map<String,Object>> reusedKey=jdbc.queryForList("SELECT order_item_id FROM morrow_points_review_reward WHERE business_key=? FOR UPDATE",businessKey);
                if(!reusedKey.isEmpty())throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            Map<String,Object> row=raced.get(0);
            if(number(row.get("user_id"))!=userId||number(row.get("review_id"))!=review||!Objects.equals(row.get("business_key"),businessKey))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            Map<String,Object> replay=ledgerByBusinessKey(businessKey);if(replay==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return replay;
        }
        return grant(userId,"REVIEW_REWARD",businessKey,5,"主评价审核通过奖励",null);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> signIn(long userId, String idempotencyKey) {
        requireKey(idempotencyKey);
        lockUser(userId);
        ensureAccount(userId);
        expireDue(userId);
        LocalDate today = LocalDate.now(clock.withZone(BUSINESS_ZONE));
        List<Map<String, Object>> todaySign = jdbc.queryForList("SELECT idempotency_key FROM morrow_points_sign_in WHERE user_id=? AND beijing_date=? FOR UPDATE", userId, today);
        if (!todaySign.isEmpty()) {
            Map<String, Object> account = account(userId);
            return signResult(true, 0, account);
        }
        List<Map<String, Object>> repeatedKey = jdbc.queryForList("SELECT beijing_date FROM morrow_points_sign_in WHERE user_id=? AND idempotency_key=? FOR UPDATE", userId, idempotencyKey);
        if (!repeatedKey.isEmpty()) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        List<Map<String, Object>> latest = jdbc.queryForList("SELECT beijing_date,consecutive_days FROM morrow_points_sign_in WHERE user_id=? ORDER BY beijing_date DESC LIMIT 1 FOR UPDATE", userId);
        LocalDate previous = latest.isEmpty() ? null : asDate(latest.get(0).get("beijing_date"));
        int previousDays = latest.isEmpty() ? 0 : Math.toIntExact(number(latest.get(0).get("consecutive_days")));
        int streak = PointsPolicy.nextConsecutiveDays(previous, previousDays, today);
        int reward = PointsPolicy.rewardForConsecutiveDays(streak);
        String key = "sign-in-" + userId + "-" + today;
        jdbc.update("INSERT INTO morrow_points_sign_in(user_id,beijing_date,idempotency_key,consecutive_days,reward_points,created_at) VALUES(?,?,?,?,?,?)",
                userId, today, idempotencyKey, streak, reward, Timestamp.from(clock.instant()));
        String grantKey = key;
        long batchId = insertBatch(userId, "SIGN_IN", grantKey, reward, clock.instant().plus(Duration.ofDays(365)));
        updateAccount(userId, reward, 0, reward);
        insertLedger(userId, batchId, "SIGN_IN", grantKey, reward, "每日签到", clock.instant().plus(Duration.ofDays(365)));
        return signResult(false, reward, account(userId));
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> adjust(long actorId, long userId, long delta, String reason, String idempotencyKey,
                                      Instant requestedExpiry, long expectedVersion) {
        requireKey(idempotencyKey);
        if (delta == 0 || delta < -1_000_000 || delta > 1_000_000) throw field("delta", "必须为非零且不超过1000000的整数");
        if (reason == null || reason.isBlank() || reason.length() > 500) throw field("reason", "请填写不超过500字的原因");
        lockUser(userId); ensureAccount(userId); expireDue(userId);
        String businessKey = "admin-adjust-" + digest(actorId+":"+idempotencyKey);
        String requestDigest=digest(userId+"|"+delta+"|"+reason+"|"+(requestedExpiry==null?"AUTO_365D":requestedExpiry.toString())+"|"+expectedVersion);
        List<Map<String,Object>> oldOperation=jdbc.queryForList("SELECT request_digest,business_key FROM morrow_points_adjust_operation WHERE operation_key=? FOR UPDATE",businessKey);
        if(!oldOperation.isEmpty()) {
            if(!Objects.equals(oldOperation.get(0).get("request_digest"),requestDigest))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            Map<String,Object> replay=ledgerByBusinessKey(businessKey);if(replay==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return replay;
        }
        Map<String, Object> account = accountRowForUpdate(userId);
        long currentVersion = number(account.get("version"));
        if (currentVersion != expectedVersion) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        long batchId = 0;
        Instant expires = requestedExpiry == null ? clock.instant().plus(Duration.ofDays(365)) : requestedExpiry;
        if (delta > 0) {
            if (!expires.isAfter(clock.instant())) throw field("expiresAt", "到期时间必须在未来");
            batchId = insertBatch(userId, "ADMIN_ADJUSTMENT", businessKey, delta, expires);
            updateAccount(userId, delta, 0, delta);
        } else {
            long removal = -delta;
            if (number(account.get("available_points")) < removal) throw ApiV1Exception.rejected("POINTS_INSUFFICIENT");
            List<Map<String, Object>> batches = jdbc.queryForList("SELECT batch_id,available_points,expires_at FROM morrow_points_batch WHERE user_id=? AND available_points>0 AND expires_at>? ORDER BY expires_at,batch_id FOR UPDATE",
                    userId, Timestamp.from(clock.instant()));
            long remaining = removal;
            for (Map<String, Object> row : batches) {
                long take = Math.min(remaining, number(row.get("available_points")));
                if (take <= 0) continue;
                jdbc.update("UPDATE morrow_points_batch SET available_points=available_points-? WHERE batch_id=?", take, row.get("batch_id"));
                remaining -= take;
                if (remaining == 0) break;
            }
            if (remaining != 0) throw ApiV1Exception.rejected("POINTS_INSUFFICIENT");
            updateAccount(userId, -removal, 0, -removal);
        }
        Map<String,Object> result=insertLedger(userId, batchId == 0 ? null : batchId, "ADJUSTMENT", businessKey, delta, reason, delta > 0 ? expires : null);
        jdbc.update("INSERT INTO morrow_points_adjust_operation(operation_key,request_digest,business_key,actor_id,user_id) VALUES(?,?,?,?,?)",businessKey,requestDigest,businessKey,actorId,userId);
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reserve(long userId, String businessKey, String paymentGroupId, long points,
                                       long postCouponGoodsFee, String requestDigest,List<PointsReservationLineDTO> lines) {
        requireBusinessKey(businessKey); requireBusinessKey(paymentGroupId);
        if (points < 0) throw field("points", "积分不能为负数");
        if (points == 0) return Map.of("status", "NOT_REQUIRED", "points", 0L, "pointsFee", 0L);
        if(lines==null||lines.isEmpty()||lines.size()>100)throw field("lines","积分抵扣必须关联订单明细");
        Map<Long,Long> pointsByItem=new TreeMap<>();
        for(PointsReservationLineDTO line:lines){if(line==null||line.orderItemId()==null||line.points()==null||line.points()<0)throw field("lines","积分明细无效");long orderItemId=parsePositiveId(line.orderItemId());if(pointsByItem.putIfAbsent(orderItemId,line.points())!=null)throw field("lines","订单明细不能重复");}
        long lineTotal=pointsByItem.values().stream().mapToLong(Long::longValue).reduce(0L,Math::addExact);
        if(lineTotal!=points)throw field("lines","订单明细积分分摊与总积分不一致");
        if (postCouponGoodsFee < 0 || points > PointsPolicy.maximumDeductiblePoints(postCouponGoodsFee)) throw ApiV1Exception.rejected("POINTS_LIMIT_EXCEEDED");
        if (requestDigest == null || !requestDigest.matches("[0-9a-fA-F]{64}")) throw field("requestDigest", "必须为SHA-256摘要");
        lockUser(userId); ensureAccount(userId);
        expireDue(userId);
        Map<String, Object> existing = reservationByKey(businessKey);
        if (existing != null) {
            if (number(existing.get("user_id"))!=userId
                    ||!Objects.equals(existing.get("payment_group_id"),paymentGroupId)
                    ||number(existing.get("points"))!=points||number(existing.get("points_fee"))!=points
                    ||!requestDigest.equalsIgnoreCase(Objects.toString(existing.get("request_digest"))))
                throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            Map<Long, Long> persistedLines = new TreeMap<>();
            for (Map<String, Object> allocation : jdbc.queryForList(
                    "SELECT order_item_id,SUM(points) AS points FROM morrow_points_reservation_batch WHERE reservation_id=? GROUP BY order_item_id",
                    existing.get("reservation_id"))) {
                persistedLines.put(number(allocation.get("order_item_id")), number(allocation.get("points")));
            }
            pointsByItem.values().removeIf(value -> value == 0);
            if (!persistedLines.equals(pointsByItem)) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            return reservationResult(existing);
        }
        Map<String,Object> groupReservation=reservationByGroup(userId,paymentGroupId);
        if(groupReservation!=null)throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        Map<String, Object> account = accountRowForUpdate(userId);
        if (number(account.get("available_points")) < points) throw ApiV1Exception.rejected("POINTS_INSUFFICIENT");
        List<Map<String, Object>> batches = jdbc.queryForList("SELECT batch_id,available_points FROM morrow_points_batch WHERE user_id=? AND available_points>0 AND expires_at>? ORDER BY expires_at,batch_id FOR UPDATE",
                userId, Timestamp.from(clock.instant()));
        long remaining = points;
        for (Map<String, Object> batch : batches) { long take=Math.min(remaining,number(batch.get("available_points")));remaining-=take;if(remaining==0)break; }
        if (remaining != 0) throw ApiV1Exception.rejected("POINTS_INSUFFICIENT");
        long reservationId = insertReservation(userId, businessKey, paymentGroupId, requestDigest, points, points);
        Map<Long,Long> remainingByItem=new TreeMap<>(pointsByItem);long reservedTotal=0;
        for (Map<String, Object> batch : batches) {
            long batchRemaining=number(batch.get("available_points"));if(batchRemaining<=0)continue;
            for(Map.Entry<Long,Long> line:remainingByItem.entrySet()){
                long take=Math.min(batchRemaining,line.getValue());if(take<=0)continue;
                jdbc.update("INSERT INTO morrow_points_reservation_batch(reservation_id,batch_id,order_item_id,points) VALUES(?,?,?,?)",reservationId,batch.get("batch_id"),line.getKey(),take);
                line.setValue(line.getValue()-take);batchRemaining-=take;reservedTotal=Math.addExact(reservedTotal,take);
                if(batchRemaining==0)break;
            }
            long batchAllocated=number(batch.get("available_points"))-batchRemaining;
            if(batchAllocated>0)jdbc.update("UPDATE morrow_points_batch SET available_points=available_points-?,reserved_points=reserved_points+? WHERE batch_id=?",batchAllocated,batchAllocated,batch.get("batch_id"));
        }
        if(reservedTotal!=points||remainingByItem.values().stream().anyMatch(v->v!=0))throw ApiV1Exception.rejected("POINTS_INSUFFICIENT");
        updateAccount(userId, -points, points, 0);
        return Map.of("reservationId", Long.toString(reservationId), "status", "RESERVED", "points", points, "pointsFee", points);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> confirmPaid(long userId, String paymentGroupId, String verifiedEventKey) {
        requireBusinessKey(paymentGroupId); requireBusinessKey(verifiedEventKey);
        lockUser(userId); ensureAccount(userId);
        Map<String, Object> reservation = reservationByGroup(userId, paymentGroupId);
        if (reservation == null || "NOT_REQUIRED".equals(reservation.get("status"))) return Map.of("status", "NOT_REQUIRED");
        if ("CONSUMED".equals(reservation.get("status"))) return reservationResult(reservation);
        if (!"RESERVED".equals(reservation.get("status"))) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        long reservationId = number(reservation.get("reservation_id"));
        long points = number(reservation.get("points"));
        List<Map<String, Object>> allocations = settlementAllocations(reservationId, userId, points);
        for (Map<String, Object> allocation : allocations) {
            if (jdbc.update("UPDATE morrow_points_batch SET reserved_points=reserved_points-?,consumed_points=consumed_points+? WHERE batch_id=? AND user_id=? AND reserved_points>=?",
                    allocation.get("points"), allocation.get("points"), allocation.get("batch_id"), userId, allocation.get("points")) != 1) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
        }
        updateAccount(userId, 0, -points, -points);
        if (jdbc.update("UPDATE morrow_points_reservation SET status='CONSUMED' WHERE reservation_id=? AND status='RESERVED'", reservationId) != 1)
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        return insertLedger(userId, null, "DEDUCTION", "points-paid-" + paymentGroupId, -points, "订单支付抵扣积分", null);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> releaseUnpaid(long userId, String paymentGroupId, String closeId) {
        requireBusinessKey(paymentGroupId); requireBusinessKey(closeId);
        lockUser(userId); ensureAccount(userId);
        Map<String, Object> reservation = reservationByGroup(userId, paymentGroupId);
        if (reservation == null) return Map.of("status", "NOT_REQUIRED");
        if ("RELEASED".equals(reservation.get("status"))) return reservationResult(reservation);
        if (!"RESERVED".equals(reservation.get("status"))) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        long reservationId = number(reservation.get("reservation_id"));
        long points = number(reservation.get("points"));
        long returned = 0, expired = 0;
        List<Map<String, Object>> allocations = settlementAllocations(reservationId, userId, points);
        Instant releasedAt = clock.instant();
        for (Map<String, Object> allocation : allocations) {
            long amount = number(allocation.get("points"));
            int changed;
            if (instant(allocation.get("expires_at")).isAfter(releasedAt)) {
                changed = jdbc.update("UPDATE morrow_points_batch SET reserved_points=reserved_points-?,available_points=available_points+? WHERE batch_id=? AND user_id=? AND reserved_points>=?", amount, amount, allocation.get("batch_id"), userId, amount);
                returned += amount;
            } else {
                changed = jdbc.update("UPDATE morrow_points_batch SET reserved_points=reserved_points-? WHERE batch_id=? AND user_id=? AND reserved_points>=?", amount, allocation.get("batch_id"), userId, amount);
                expired += amount;
            }
            if (changed != 1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        updateAccount(userId, returned, -points, -expired);
        if (jdbc.update("UPDATE morrow_points_reservation SET status='RELEASED' WHERE reservation_id=? AND status='RESERVED'", reservationId) != 1)
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if (expired > 0) insertLedger(userId, null, "EXPIRY",
                "pts-exp-rel-" + digest(closeId + "|" + paymentGroupId), -expired,
                "订单关闭时原积分批次已到期", null);
        return Map.of("status", "RELEASED", "points", points, "expiredPoints", expired);
    }

    private List<Map<String, Object>> settlementAllocations(long reservationId, long userId, long points) {
        // A missing/orphaned batch must never let the account and its FEFO source lots diverge.
        List<Map<String, Object>> allocations = jdbc.queryForList(
                "SELECT rb.batch_id,rb.points,b.user_id AS batch_user_id,b.expires_at FROM morrow_points_reservation_batch rb LEFT JOIN morrow_points_batch b ON b.batch_id=rb.batch_id WHERE rb.reservation_id=? ORDER BY rb.batch_id,rb.order_item_id FOR UPDATE",
                reservationId);
        long total = 0;
        for (Map<String, Object> allocation : allocations) {
            Object batchUser = allocation.get("batch_user_id");
            long amount = number(allocation.get("points"));
            if (batchUser == null || number(batchUser) != userId || allocation.get("expires_at") == null || amount <= 0 || amount > points - total)
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            total += amount;
        }
        if (points <= 0 || total != points) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return allocations;
    }

    @Transactional(readOnly=true)
    public Map<String,Object> queryResult(long userId,String businessKey) {
        requireBusinessKey(businessKey);List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM morrow_points_reservation WHERE business_key=?",businessKey);
        if(rows.isEmpty())return Map.of("status","NOT_FOUND","businessKey",businessKey);
        Map<String,Object> row=rows.get(0);if(number(row.get("user_id"))!=userId)throw ApiV1Exception.rejected("NOT_FOUND");
        Map<String,Object> result=reservationResult(row);result.put("businessKey",businessKey);result.put("paymentGroupId",row.get("payment_group_id"));result.put("requestDigest",row.get("request_digest"));return result;
    }

    private Map<String, Object> signResult(boolean already, int reward, Map<String, Object> account) {
        Map<String, Object> result = new LinkedHashMap<>(); result.put("alreadySigned", already); result.put("rewardPoints", reward); result.put("account", account); return result;
    }
    private Map<String, Object> accountRow(long userId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT ledger_balance,available_points,reserved_points,version FROM morrow_points_account WHERE user_id=?", userId);
        if (rows.isEmpty()) return Map.of("ledger_balance", 0L, "available_points", 0L, "reserved_points", 0L, "version", 1L);
        return rows.get(0);
    }
    private Map<String, Object> accountRowForUpdate(long userId) {
        return jdbc.queryForMap("SELECT ledger_balance,available_points,reserved_points,version FROM morrow_points_account WHERE user_id=? FOR UPDATE", userId);
    }
    private void lockUser(long userId) {
        if (userId <= 0 || jdbc.queryForList("SELECT user_id FROM user WHERE user_id=? FOR UPDATE", userId).isEmpty()) throw ApiV1Exception.rejected("NOT_FOUND");
    }
    private void expireDue(long userId) {
        // Locking the parent user row serializes expiry against grant, reserve and adjustment.
        lockUser(userId); ensureAccount(userId);
        List<Map<String,Object>> due=jdbc.queryForList("SELECT batch_id,available_points,expires_at FROM morrow_points_batch WHERE user_id=? AND available_points>0 AND expires_at<=? ORDER BY expires_at,batch_id FOR UPDATE",userId,Timestamp.from(clock.instant()));
        for(Map<String,Object> row:due) {
            long available=number(row.get("available_points")); long batchId=number(row.get("batch_id"));
            if(available<=0) continue;
            jdbc.update("UPDATE morrow_points_batch SET available_points=0 WHERE batch_id=? AND available_points=?",batchId,available);
            updateAccount(userId,-available,0,-available);
            insertLedger(userId,batchId,"EXPIRY","points-expiry-"+batchId,-available,"积分批次到期",instant(row.get("expires_at")));
        }
    }
    private void ensureAccount(long userId) { jdbc.update("INSERT IGNORE INTO morrow_points_account(user_id) VALUES(?)", userId); }
    private void updateAccount(long userId, long availableDelta, long reservedDelta, long balanceDelta) {
        int changed = jdbc.update("UPDATE morrow_points_account SET available_points=available_points+?,reserved_points=reserved_points+?,ledger_balance=ledger_balance+?,version=version+1 WHERE user_id=? AND available_points+?>=0 AND available_points+?<=2147483647 AND reserved_points+?>=0 AND reserved_points+?<=2147483647 AND ledger_balance+? BETWEEN -9007199254740991 AND 9007199254740991",
                availableDelta, reservedDelta, balanceDelta, userId, availableDelta, availableDelta, reservedDelta, reservedDelta, balanceDelta);
        if (changed != 1) throw ApiV1Exception.rejected("POINTS_INSUFFICIENT");
    }
    private long insertBatch(long userId, String type, String key, long points, Instant expires) {
        if (points <= 0) throw new IllegalArgumentException("points must be positive");
        GeneratedKeyHolder holder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var ps = connection.prepareStatement("INSERT INTO morrow_points_batch(user_id,grant_type,business_key,granted_points,available_points,expires_at,created_at) VALUES(?,?,?,?,?,?,?)", new String[]{"batch_id"});
            ps.setLong(1, userId); ps.setString(2, type); ps.setString(3, key); ps.setLong(4, points); ps.setLong(5, points); ps.setTimestamp(6, Timestamp.from(expires)); ps.setTimestamp(7, Timestamp.from(clock.instant())); return ps;
        }, holder);
        long batchId=Objects.requireNonNull(holder.getKey()).longValue();
        Instant notifyAt=expires.minus(Duration.ofDays(3));
        if(notifyAt.isBefore(clock.instant())) notifyAt=clock.instant();
        jdbc.update("INSERT INTO morrow_points_expiry_notice_outbox(user_id,batch_id,notice_key,points,expires_at,notify_at,status) VALUES(?,?,?,?,?,?,'PENDING')",
                userId,batchId,"points-expiry:"+batchId,points,Timestamp.from(expires),Timestamp.from(notifyAt));
        return batchId;
    }
    private Map<String, Object> insertLedger(long userId, Long batchId, String type, String key, long delta, String remark, Instant expiry) {
        long balance = number(accountRow(userId).get("ledger_balance"));
        GeneratedKeyHolder holder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var ps = connection.prepareStatement("INSERT INTO morrow_points_ledger(user_id,batch_id,entry_type,business_key,delta,balance_after,batch_expires_at,remark,created_at) VALUES(?,?,?,?,?,?,?,?,?)", new String[]{"ledger_id"});
            ps.setLong(1, userId); if (batchId == null) ps.setNull(2, java.sql.Types.BIGINT); else ps.setLong(2, batchId);
            ps.setString(3, type); ps.setString(4, key); ps.setLong(5, delta); ps.setLong(6, balance); if (expiry == null) ps.setNull(7, java.sql.Types.TIMESTAMP); else ps.setTimestamp(7, Timestamp.from(expiry));
            ps.setString(8, remark == null ? "" : remark); ps.setTimestamp(9, Timestamp.from(clock.instant())); return ps;
        }, holder);
        Map<String, Object> result = new LinkedHashMap<>(); result.put("entryId", Long.toString(Objects.requireNonNull(holder.getKey()).longValue()));
        result.put("type", type); result.put("delta", delta); result.put("balanceAfter", balance); result.put("businessId", key);
        result.put("batchExpiresAt", expiry == null ? null : UTC.format(expiry)); result.put("createdAt", UTC.format(clock.instant())); result.put("remark", remark == null ? "" : remark); return result;
    }
    private long insertReservation(long userId, String key, String group, String digest, long points, long fee) {
        GeneratedKeyHolder holder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var ps = connection.prepareStatement("INSERT INTO morrow_points_reservation(user_id,business_key,payment_group_id,request_digest,points,points_fee,status) VALUES(?,?,?,?,?,?,'RESERVED')", new String[]{"reservation_id"});
            ps.setLong(1,userId); ps.setString(2,key); ps.setString(3,group); ps.setString(4,digest.toLowerCase(Locale.ROOT)); ps.setLong(5,points); ps.setLong(6,fee); return ps;
        }, holder);
        return Objects.requireNonNull(holder.getKey()).longValue();
    }
    private Map<String, Object> ledgerByBusinessKey(String key) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT ledger_id,user_id,entry_type,delta,balance_after,business_key,batch_expires_at,created_at,remark FROM morrow_points_ledger WHERE business_key=?", key);
        if (rows.isEmpty()) return null;
        Map<String,Object> row=rows.get(0), result=new LinkedHashMap<>(); result.put("entryId",text(row.get("ledger_id"))); result.put("userId",number(row.get("user_id"))); result.put("type",row.get("entry_type")); result.put("delta",number(row.get("delta"))); result.put("balanceAfter",number(row.get("balance_after"))); result.put("businessId",row.get("business_key")); result.put("batchExpiresAt",row.get("batch_expires_at")==null?null:UTC.format(instant(row.get("batch_expires_at")))); result.put("createdAt",UTC.format(instant(row.get("created_at")))); result.put("remark",row.get("remark")); return result;
    }
    private Map<String,Object> reservationByKey(String key) { List<Map<String,Object>> r=jdbc.queryForList("SELECT * FROM morrow_points_reservation WHERE business_key=? FOR UPDATE",key); return r.isEmpty()?null:r.get(0); }
    private Map<String,Object> reservationByGroup(long userId,String group) { List<Map<String,Object>> r=jdbc.queryForList("SELECT * FROM morrow_points_reservation WHERE user_id=? AND payment_group_id=? FOR UPDATE",userId,group); return r.isEmpty()?null:r.get(0); }
    private Map<String,Object> reservationResult(Map<String,Object> row) { Map<String,Object> m=new LinkedHashMap<>(); m.put("reservationId",text(row.get("reservation_id"))); m.put("status",row.get("status")); m.put("points",number(row.get("points"))); m.put("pointsFee",number(row.get("points_fee"))); return m; }
    private static void requireKey(String key) { if (key == null || !key.matches("[A-Za-z0-9_-]{16,128}")) throw field("Idempotency-Key", "幂等键格式无效"); }
    private static void requireBusinessKey(String key) { if (key == null || !key.matches("[A-Za-z0-9_-]{1,80}")) throw field("businessKey", "业务键格式无效"); }
    private static ApiV1Exception field(String name,String message) { return ApiV1Exception.fieldError("VALIDATION_FAILED",name,message); }
    private static long number(Object n) { return n instanceof Number x ? x.longValue() : Long.parseLong(n.toString()); }
    private static long parsePositiveId(String value){try{if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new NumberFormatException();return Long.parseLong(value);}catch(RuntimeException ex){throw field("lines.orderItemId","必须为Long范围正十进制字符串");}}
    private static String digest(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private static String text(Object n) { return n.toString(); }
    private static Instant instant(Object value) { if (value instanceof Timestamp ts) return ts.toInstant(); if (value instanceof java.util.Date d) return d.toInstant(); if (value instanceof Instant i) return i; return LocalDateTime.parse(value.toString().replace(' ','T')).toInstant(ZoneOffset.UTC); }
    private static LocalDate asDate(Object value) { return value instanceof LocalDate d ? d : LocalDate.parse(value.toString()); }
}
