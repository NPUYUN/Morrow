package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.order.bo.OrderStatusBO;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.product.dto.SkuStockLockDTO;
import com.mall4j.cloud.api.product.feign.StockConsumptionResult;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.rocketmq.config.RocketMqConstant;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.mapper.SkuStockLockMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.mapper.StockLedgerMapper;
import com.mall4j.cloud.product.mapper.ProductReviewMapper;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.model.SkuStockLock;
import com.mall4j.cloud.product.model.SkuStockLockBatch;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.product.model.SpuReviewState;
import com.mall4j.cloud.product.service.SkuStockLockService;
import com.mall4j.cloud.api.product.vo.SkuVO;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.messaging.support.GenericMessage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/** Order state changes are the only supported writers of reservation records. */
@Service
public class SkuStockLockServiceImpl implements SkuStockLockService {
    private static final Logger log = LoggerFactory.getLogger(SkuStockLockServiceImpl.class);
    private static final int PENDING = 0;
    private static final int RELEASED = -1;
    private static final int CONSUMED = 1;
    private static final int NO_RESERVATION = 2;
    private static final int ORDER_LOCK_TIMEOUT_SECONDS = 30;

    @Autowired private SkuStockLockMapper skuStockLockMapper;
    @Autowired private SpuExtensionMapper spuExtensionMapper;
    @Autowired private SkuStockMapper skuStockMapper;
    @Autowired private SkuMapper skuMapper;
    @Autowired private ProductReviewMapper productReviewMapper;
    @Autowired private StockLedgerMapper stockLedgerMapper;
    @Autowired private OrderFeignClient orderFeignClient;
    @Autowired private RocketMQTemplate stockMqTemplate;

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public ServerResponseEntity<Void> lock(List<SkuStockLockDTO> request) {
        TreeMap<Long, TreeMap<Long, Reservation>> byOrder = normalize(request);
        List<Long> orderIds = new ArrayList<>(byOrder.keySet());
        acquireReservationOrderLocks(orderIds);
        Map<Long, List<Reservation>> reservations = new LinkedHashMap<>();
        Map<Long, String> hashes = new LinkedHashMap<>();
        List<Long> ordersToReserve = new ArrayList<>();

        for (Map.Entry<Long, TreeMap<Long, Reservation>> entry : byOrder.entrySet()) {
            List<Reservation> lines = new ArrayList<>(entry.getValue().values());
            String hash = digest(lines);
            reservations.put(entry.getKey(), lines);
            hashes.put(entry.getKey(), hash);
            try {
                skuStockLockMapper.insertBatchClaimForReservation(entry.getKey(), hash);
            } catch (DuplicateKeyException alreadyClaimed) {
                // A plain INSERT takes the exclusive unique-key path for competing
                // first claims. The following FOR UPDATE reads and validates the
                // winner's immutable payload/status before this retry can succeed.
            }
        }

        Map<Long, List<SkuStockLock>> existingByOrder = groupLocks(skuStockLockMapper.listByOrderIdsForUpdate(orderIds));
        for (Long orderId : orderIds) {
            SkuStockLockBatch batch = requireBatch(orderId);
            List<SkuStockLock> existing = existingByOrder.getOrDefault(orderId, Collections.emptyList());
            String requestedHash = hashes.get(orderId);
            if (batch.getPayloadHash() == null) {
                if (!existing.isEmpty()) {
                    String oldHash = digestLocks(existing);
                    int state = uniformState(existing);
                    if (!Objects.equals(oldHash, requestedHash) || state == Integer.MIN_VALUE) {
                        throw conflict("订单库存预占记录与重试内容不一致");
                    }
                    skuStockLockMapper.setBatchPayloadIfMissing(orderId, oldHash, state);
                    batch = requireBatch(orderId);
                } else {
                    skuStockLockMapper.setBatchPayloadIfMissing(orderId, requestedHash, PENDING);
                    batch = requireBatch(orderId);
                }
            }
            if (!Objects.equals(batch.getPayloadHash(), requestedHash)) {
                throw conflict("相同订单不能使用不同商品数量重复预占库存");
            }
            if (Objects.equals(batch.getStatus(), RELEASED) || Objects.equals(batch.getStatus(), NO_RESERVATION)) {
                throw conflict("已释放或终结的订单不能重新预占库存");
            }
            if (Objects.equals(batch.getStatus(), CONSUMED)) {
                if (existing.isEmpty() || uniformState(existing) != CONSUMED) {
                    throw conflict("订单库存预占状态不一致");
                }
                continue;
            }
            if (!existing.isEmpty()) {
                if (!sameLines(existing, reservations.get(orderId)) || uniformState(existing) != PENDING) {
                    throw conflict("订单库存预占状态不一致");
                }
                continue;
            }
            ordersToReserve.add(orderId);
        }

        if (ordersToReserve.isEmpty()) return ServerResponseEntity.success();
        List<Reservation> newLines = new ArrayList<>();
        for (Long orderId : ordersToReserve) newLines.addAll(reservations.get(orderId));
        newLines.sort(Comparator.comparing(Reservation::skuId).thenComparing(Reservation::spuId)
                .thenComparing(Reservation::orderId));
        // Keep the sale decision stable until reservation commits. Single-table
        // stock SQL avoids Seata 2.0's empty JOIN undo-image path; these row locks
        // retain the APPROVED/on-sale/SKU-ownership guard previously in that JOIN.
        lockSaleableProducts(newLines);
        validateSkuOwnership(newLines);
        Map<Long, SkuStock> stocks = lockSkuRows(newLines);
        Map<Long, Integer> spuCounts = aggregateSpu(newLines);
        lockSpuRows(spuCounts.keySet());

        List<SkuStockLock> lockRows = new ArrayList<>();
        for (Reservation line : newLines) {
            SkuStock stock = stocks.get(line.skuId());
            int changed = skuStockMapper.reserveByOrder(line.skuId(), line.count());
            if (changed != 1) throw new Mall4cloudException(ResponseEnum.NOT_STOCK, "商品 SKU 库存不足");
            stock.setStock(stock.getStock() - line.count());
            stock.setLockStock(stock.getLockStock() + line.count());
            stock.setVersion(stock.getVersion() + 1);
            lockRows.add(toLock(line));
            recordLedger(line, "RESERVE", 0, line.count(), stock, "订单库存预占");
        }
        for (Map.Entry<Long, Integer> entry : spuCounts.entrySet()) {
            if (spuExtensionMapper.reserveByOrder(entry.getKey(), entry.getValue()) != 1) {
                throw new Mall4cloudException(ResponseEnum.NOT_STOCK, "商品 SPU 可售库存不足");
            }
        }
        skuStockLockMapper.saveBatch(lockRows);

        SendStatus sendStatus = stockMqTemplate.syncSend(RocketMqConstant.STOCK_UNLOCK_TOPIC,
                new GenericMessage<>(ordersToReserve), RocketMqConstant.TIMEOUT,
                RocketMqConstant.CANCEL_ORDER_DELAY_LEVEL + 1).getSendStatus();
        if (!Objects.equals(sendStatus, SendStatus.SEND_OK)) {
            throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        }
        return ServerResponseEntity.success();
    }

    private void acquireReservationOrderLocks(List<Long> orderIds) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        List<Long> acquired = new ArrayList<>();
        try {
            for (Long orderId : orderIds) {
                Integer result = skuStockLockMapper.acquireReservationOrderLock(orderId,
                        ORDER_LOCK_TIMEOUT_SECONDS);
                if (!Integer.valueOf(1).equals(result)) {
                    throw new Mall4cloudException("订单库存预留正在处理中，请稍后重试");
                }
                acquired.add(orderId);
            }
        } catch (RuntimeException failure) {
            releaseReservationOrderLocks(acquired);
            throw failure;
        }
        List<Long> locksToRelease = List.copyOf(acquired);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                releaseReservationOrderLocks(locksToRelease);
            }
        });
    }

    private void releaseReservationOrderLocks(List<Long> orderIds) {
        for (int i = orderIds.size() - 1; i >= 0; i--) {
            Long orderId = orderIds.get(i);
            try {
                Integer released = skuStockLockMapper.releaseReservationOrderLock(orderId);
                if (!Integer.valueOf(1).equals(released)) {
                    log.error("Could not release MySQL reservation mutex for order {}", orderId);
                }
            } catch (RuntimeException failure) {
                // Closing the transaction-bound connection also releases GET_LOCK.
                log.error("Failed to release MySQL reservation mutex for order {}", orderId, failure);
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unlockStock(List<Long> orderIds) {
        List<Long> normalized = normalizeOrderIds(orderIds);
        if (normalized.isEmpty()) return;
        ServerResponseEntity<List<OrderStatusBO>> response = orderFeignClient.getOrdersStatus(normalized);
        if (!response.isSuccess() || response.getData() == null) {
            throw new Mall4cloudException("暂时无法确认订单状态，库存释放稍后重试");
        }
        Map<Long, Integer> statuses = new LinkedHashMap<>();
        for (OrderStatusBO status : response.getData()) statuses.put(status.getOrderId(), status.getStatus());
        List<Long> closed = new ArrayList<>();
        List<Long> unpaid = new ArrayList<>();
        for (Long orderId : normalized) {
            Integer status = statuses.get(orderId);
            // OrderService returns an explicit null status for a requested order that was never created.
            // A missing response row is different: the state lookup was incomplete, so do not release.
            if (!statuses.containsKey(orderId)) {
                throw new Mall4cloudException("暂时无法确认订单状态，库存释放稍后重试");
            }
            if (status == null || Objects.equals(status, OrderStatus.CLOSE.value())) closed.add(orderId);
            else if (Objects.equals(status, OrderStatus.UNPAY.value())) unpaid.add(orderId);
        }
        // A cancel event can reach MQ before the order transaction commits. Acknowledging
        // UNPAY while its reservation is still pending loses that event until the delayed
        // fallback. Reject this delivery so MQ redelivers after the authoritative close.
        // Do this before changing any closed orders in a mixed message: the retry is atomic.
        if (!unpaid.isEmpty() && skuStockLockMapper.countPendingByOrderIds(unpaid) > 0) {
            throw new Mall4cloudException("订单仍未付款且库存预占未终结，稍后重试库存释放");
        }
        releaseClosedOrders(closed);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markerStockUse(List<Long> orderIds) {
        StockConsumptionResult result = consumeStock(orderIds);
        if (result.getOrders().stream().anyMatch(o -> !"CONSUMED".equals(o.getStatus())
                && !"ALREADY_CONSUMED".equals(o.getStatus()))) {
            log.error("Stock settlement requires payment recovery; orderIds={}, statuses={}",
                    normalizeOrderIds(orderIds), result.getOrders());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public StockConsumptionResult consumeStock(List<Long> requestOrderIds) {
        List<Long> orderIds = normalizeOrderIds(requestOrderIds);
        if (orderIds.isEmpty()) throw new Mall4cloudException("订单号不能为空");
        for (Long orderId : orderIds) skuStockLockMapper.insertBatchClaim(orderId, null);
        Map<Long, SkuStockLockBatch> batches = new LinkedHashMap<>();
        for (Long orderId : orderIds) batches.put(orderId, requireBatch(orderId));
        Map<Long, List<SkuStockLock>> locksByOrder = groupLocks(skuStockLockMapper.listByOrderIdsForUpdate(orderIds));

        Map<Long, String> outcomes = new LinkedHashMap<>();
        List<Long> pendingOrders = new ArrayList<>();
        boolean blocked = false;
        for (Long orderId : orderIds) {
            SkuStockLockBatch batch = batches.get(orderId);
            List<SkuStockLock> locks = locksByOrder.getOrDefault(orderId, Collections.emptyList());
            if (locks.isEmpty()) {
                if (Objects.equals(batch.getStatus(), PENDING)) {
                    skuStockLockMapper.updateBatchStatus(orderId, PENDING, NO_RESERVATION);
                }
                outcomes.put(orderId, "NO_RESERVATION");
                blocked = true;
                continue;
            }
            int state = uniformState(locks);
            if (batch.getPayloadHash() == null) {
                String payloadHash = digestLocks(locks);
                if (skuStockLockMapper.setBatchPayloadIfMissing(orderId, payloadHash, state) != 1) {
                    batch = requireBatch(orderId);
                } else {
                    batch.setPayloadHash(payloadHash);
                    batch.setStatus(state);
                }
                batches.put(orderId, batch);
            }
            if (state == Integer.MIN_VALUE) {
                outcomes.put(orderId, "INCONSISTENT"); blocked = true;
            } else if (state == RELEASED || Objects.equals(batch.getStatus(), RELEASED)) {
                outcomes.put(orderId, "PAYMENT_AFTER_RELEASE"); blocked = true;
            } else if (state == CONSUMED && Objects.equals(batch.getStatus(), CONSUMED)) {
                outcomes.put(orderId, "ALREADY_CONSUMED");
            } else if (state == PENDING && Objects.equals(batch.getStatus(), PENDING)) {
                outcomes.put(orderId, "PENDING"); pendingOrders.add(orderId);
            } else {
                outcomes.put(orderId, "INCONSISTENT"); blocked = true;
            }
        }

        if (blocked) {
            for (Long orderId : pendingOrders) outcomes.put(orderId, "BLOCKED");
            return result(outcomes);
        }
        if (pendingOrders.isEmpty()) return result(outcomes);

        List<SkuStockLock> pendingLocks = new ArrayList<>();
        for (Long orderId : pendingOrders) pendingLocks.addAll(locksByOrder.get(orderId));
        pendingLocks.sort(Comparator.comparing(SkuStockLock::getSkuId).thenComparing(SkuStockLock::getSpuId)
                .thenComparing(SkuStockLock::getOrderId));
        Map<Long, SkuStock> stocks = lockSkuRowsForExisting(pendingLocks);
        Map<Long, Integer> spuCounts = aggregateSpuLocks(pendingLocks);
        lockSpuRows(spuCounts.keySet());

        for (Long orderId : pendingOrders) {
            if (skuStockLockMapper.updateBatchStatus(orderId, PENDING, CONSUMED) != 1) {
                throw new Mall4cloudException("订单库存状态已变化，请重新核对支付结果");
            }
        }
        for (SkuStockLock lock : pendingLocks) {
            if (skuStockLockMapper.updateStatusById(lock.getId(), PENDING, CONSUMED) != 1) {
                throw new Mall4cloudException("订单库存状态已变化，请重新核对支付结果");
            }
            SkuStock stock = stocks.get(lock.getSkuId());
            if (skuStockMapper.consumeReservation(lock.getSkuId(), lock.getCount()) != 1) {
                throw new Mall4cloudException("库存预占与实物库存不一致");
            }
            stock.setActualStock(stock.getActualStock() - lock.getCount());
            stock.setLockStock(stock.getLockStock() - lock.getCount());
            stock.setVersion(stock.getVersion() + 1);
            recordLedger(lock.getSkuId(), String.valueOf(lock.getOrderId()), "PAY_DEDUCT",
                    -lock.getCount(), -lock.getCount(), stock, "订单支付扣减");
        }
        for (Map.Entry<Long, Integer> entry : spuCounts.entrySet()) {
            if (spuExtensionMapper.consumeReservation(entry.getKey(), entry.getValue()) != 1) {
                throw new Mall4cloudException("SPU 库存预占与实物库存不一致");
            }
        }
        for (Long orderId : pendingOrders) outcomes.put(orderId, "CONSUMED");
        return result(outcomes);
    }

    private void releaseClosedOrders(List<Long> orderIds) {
        if (orderIds.isEmpty()) return;
        for (Long orderId : orderIds) skuStockLockMapper.insertBatchClaim(orderId, null);
        Map<Long, SkuStockLockBatch> batches = new LinkedHashMap<>();
        for (Long orderId : orderIds) batches.put(orderId, requireBatch(orderId));
        Map<Long, List<SkuStockLock>> locksByOrder = groupLocks(skuStockLockMapper.listByOrderIdsForUpdate(orderIds));
        List<Long> pendingOrders = new ArrayList<>();
        List<SkuStockLock> pendingLocks = new ArrayList<>();

        for (Long orderId : orderIds) {
            List<SkuStockLock> locks = locksByOrder.getOrDefault(orderId, Collections.emptyList());
            if (locks.isEmpty()) continue;
            int state = uniformState(locks);
            SkuStockLockBatch batch = batches.get(orderId);
            if (batch.getPayloadHash() == null) {
                if (state == Integer.MIN_VALUE) throw new Mall4cloudException("库存锁记录状态不一致");
                String hash = digestLocks(locks);
                skuStockLockMapper.setBatchPayloadIfMissing(orderId, hash, state);
                batch = requireBatch(orderId);
            }
            if (state == Integer.MIN_VALUE) throw new Mall4cloudException("库存锁记录状态不一致");
            if (state == PENDING && Objects.equals(batch.getStatus(), PENDING)) {
                pendingOrders.add(orderId);
                pendingLocks.addAll(locks);
            }
        }
        if (pendingLocks.isEmpty()) return;
        pendingLocks.sort(Comparator.comparing(SkuStockLock::getSkuId).thenComparing(SkuStockLock::getSpuId)
                .thenComparing(SkuStockLock::getOrderId));
        Map<Long, SkuStock> stocks = lockSkuRowsForExisting(pendingLocks);
        Map<Long, Integer> spuCounts = aggregateSpuLocks(pendingLocks);
        lockSpuRows(spuCounts.keySet());

        for (Long orderId : pendingOrders) {
            if (skuStockLockMapper.updateBatchStatus(orderId, PENDING, RELEASED) != 1) {
                throw new Mall4cloudException("订单库存状态已变化，请稍后重试");
            }
        }
        for (SkuStockLock lock : pendingLocks) {
            if (skuStockLockMapper.updateStatusById(lock.getId(), PENDING, RELEASED) != 1) {
                throw new Mall4cloudException("订单库存状态已变化，请稍后重试");
            }
            SkuStock stock = stocks.get(lock.getSkuId());
            if (skuStockMapper.releaseReservation(lock.getSkuId(), lock.getCount()) != 1) {
                throw new Mall4cloudException("库存预占记录与可售库存不一致");
            }
            stock.setStock(stock.getStock() + lock.getCount());
            stock.setLockStock(stock.getLockStock() - lock.getCount());
            stock.setVersion(stock.getVersion() + 1);
            recordLedger(lock.getSkuId(), String.valueOf(lock.getOrderId()), "RELEASE",
                    0, -lock.getCount(), stock, "订单关闭释放预占");
        }
        for (Map.Entry<Long, Integer> entry : spuCounts.entrySet()) {
            if (spuExtensionMapper.releaseReservation(entry.getKey(), entry.getValue()) != 1) {
                throw new Mall4cloudException("SPU 库存预占记录与可售库存不一致");
            }
        }
    }

    private TreeMap<Long, TreeMap<Long, Reservation>> normalize(List<SkuStockLockDTO> request) {
        if (request == null || request.isEmpty()) throw new Mall4cloudException("库存预占明细不能为空");
        TreeMap<Long, TreeMap<Long, Reservation>> byOrder = new TreeMap<>();
        for (SkuStockLockDTO dto : request) {
            if (dto == null || positive(dto.getOrderId()) == null || positive(dto.getSpuId()) == null
                    || positive(dto.getSkuId()) == null || dto.getCount() == null || dto.getCount() <= 0) {
                throw new Mall4cloudException("库存预占参数无效");
            }
            TreeMap<Long, Reservation> lines = byOrder.computeIfAbsent(dto.getOrderId(), ignored -> new TreeMap<>());
            Reservation previous = lines.get(dto.getSkuId());
            if (previous != null && !Objects.equals(previous.spuId(), dto.getSpuId())) {
                throw new Mall4cloudException("同一 SKU 不能关联多个 SPU");
            }
            try {
                int count = Math.addExact(dto.getCount(), previous == null ? 0 : previous.count());
                lines.put(dto.getSkuId(), new Reservation(dto.getOrderId(), dto.getSpuId(), dto.getSkuId(), count));
            } catch (ArithmeticException exception) {
                throw new Mall4cloudException("库存预占数量溢出");
            }
        }
        return byOrder;
    }

    private void validateSkuOwnership(List<Reservation> reservations) {
        for (Reservation line : reservations) {
            SkuVO sku = skuMapper.getSkuBySkuIdForUpdate(line.skuId());
            if (sku == null || !Objects.equals(sku.getSpuId(), line.spuId())
                    || !Integer.valueOf(1).equals(sku.getStatus())) {
                throw new Mall4cloudException("SKU 不可售或与 SPU 不匹配");
            }
        }
    }

    private void lockSaleableProducts(List<Reservation> reservations) {
        TreeSet<Long> ids = new TreeSet<>();
        for (Reservation line : reservations) ids.add(line.spuId());
        for (Long spuId : ids) {
            SpuReviewState spu = productReviewMapper.getStateForUpdate(spuId);
            if (spu == null || !Integer.valueOf(1).equals(spu.getStatus())
                    || !"APPROVED".equals(spu.getReviewStatus())) {
                throw new Mall4cloudException("商品未通过审核或已下架，无法预占库存");
            }
        }
    }

    private Map<Long, SkuStock> lockSkuRows(List<Reservation> lines) {
        TreeSet<Long> ids = new TreeSet<>();
        for (Reservation line : lines) ids.add(line.skuId());
        Map<Long, SkuStock> stocks = new LinkedHashMap<>();
        for (Long skuId : ids) stocks.put(skuId, requireStock(skuStockMapper.getBySkuIdForUpdate(skuId), skuId));
        return stocks;
    }

    private Map<Long, SkuStock> lockSkuRowsForExisting(List<SkuStockLock> locks) {
        TreeSet<Long> ids = new TreeSet<>();
        for (SkuStockLock lock : locks) ids.add(lock.getSkuId());
        Map<Long, SkuStock> stocks = new LinkedHashMap<>();
        for (Long skuId : ids) stocks.put(skuId, requireStock(skuStockMapper.getBySkuIdForUpdate(skuId), skuId));
        return stocks;
    }

    private void lockSpuRows(Iterable<Long> ids) {
        TreeSet<Long> sorted = new TreeSet<>();
        ids.forEach(sorted::add);
        for (Long spuId : sorted) {
            SpuExtension extension = spuExtensionMapper.getBySpuIdForUpdate(spuId);
            if (extension == null) throw new Mall4cloudException("商品库存记录不存在");
        }
    }

    private SkuStock requireStock(SkuStock stock, Long skuId) {
        if (stock == null || stock.getActualStock() == null || stock.getLockStock() == null
                || stock.getStock() == null || stock.getVersion() == null) {
            throw new Mall4cloudException("SKU 库存记录不存在或版本未初始化: " + skuId);
        }
        return stock;
    }

    private Map<Long, Integer> aggregateSpu(List<Reservation> lines) {
        Map<Long, Integer> totals = new TreeMap<>();
        for (Reservation line : lines) totals.merge(line.spuId(), line.count(), Math::addExact);
        return totals;
    }

    private Map<Long, Integer> aggregateSpuLocks(List<SkuStockLock> locks) {
        Map<Long, Integer> totals = new TreeMap<>();
        for (SkuStockLock lock : locks) totals.merge(lock.getSpuId(), lock.getCount(), Math::addExact);
        return totals;
    }

    private List<Long> normalizeOrderIds(List<Long> orderIds) {
        TreeSet<Long> result = new TreeSet<>();
        if (orderIds != null) for (Long id : orderIds) {
            if (positive(id) == null) throw new Mall4cloudException("订单号无效");
            result.add(id);
        }
        return new ArrayList<>(result);
    }

    private Long positive(Long value) { return value != null && value > 0 ? value : null; }

    private SkuStockLockBatch requireBatch(Long orderId) {
        SkuStockLockBatch batch = skuStockLockMapper.getBatchForUpdate(orderId);
        if (batch == null) throw new Mall4cloudException("订单库存幂等记录无法获取");
        return batch;
    }

    private Map<Long, List<SkuStockLock>> groupLocks(List<SkuStockLock> locks) {
        Map<Long, List<SkuStockLock>> result = new LinkedHashMap<>();
        if (locks != null) for (SkuStockLock lock : locks) {
            result.computeIfAbsent(lock.getOrderId(), ignored -> new ArrayList<>()).add(lock);
        }
        return result;
    }

    private int uniformState(List<SkuStockLock> locks) {
        if (locks.isEmpty()) return Integer.MIN_VALUE;
        int state = locks.get(0).getStatus();
        for (SkuStockLock lock : locks) if (!Objects.equals(lock.getStatus(), state)) return Integer.MIN_VALUE;
        return state;
    }

    private boolean sameLines(List<SkuStockLock> existing, List<Reservation> requested) {
        if (existing.size() != requested.size()) return false;
        Map<Long, Reservation> expected = new TreeMap<>();
        for (Reservation line : requested) expected.put(line.skuId(), line);
        for (SkuStockLock lock : existing) {
            Reservation line = expected.get(lock.getSkuId());
            if (line == null || !Objects.equals(lock.getSpuId(), line.spuId())
                    || !Objects.equals(lock.getCount(), line.count())) return false;
        }
        return true;
    }

    private String digest(List<Reservation> lines) {
        StringBuilder canonical = new StringBuilder();
        lines.stream().sorted(Comparator.comparing(Reservation::skuId)).forEach(line -> canonical
                .append(line.spuId()).append(':').append(line.skuId()).append(':').append(line.count()).append(';'));
        return sha256(canonical.toString());
    }

    private String digestLocks(List<SkuStockLock> locks) {
        List<Reservation> lines = new ArrayList<>();
        for (SkuStockLock lock : locks) lines.add(new Reservation(lock.getOrderId(), lock.getSpuId(),
                lock.getSkuId(), lock.getCount()));
        return digest(lines);
    }

    private String sha256(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private SkuStockLock toLock(Reservation line) {
        SkuStockLock lock = new SkuStockLock();
        lock.setOrderId(line.orderId()); lock.setSpuId(line.spuId()); lock.setSkuId(line.skuId());
        lock.setCount(line.count()); lock.setStatus(PENDING);
        return lock;
    }

    private void recordLedger(Reservation line, String kind, int actualDelta, int reservedDelta,
                              SkuStock stock, String reason) {
        recordLedger(line.skuId(), String.valueOf(line.orderId()), kind, actualDelta, reservedDelta, stock, reason);
    }

    private void recordLedger(SkuStockLock lock, String kind, int actualDelta, int reservedDelta,
                              SkuStock stock, String reason) {
        recordLedger(lock.getSkuId(), String.valueOf(lock.getOrderId()), kind, actualDelta, reservedDelta, stock, reason);
    }

    private void recordLedger(Long skuId, String businessId, String kind, int actualDelta, int reservedDelta,
                              SkuStock stock, String reason) {
        if (stockLedgerMapper.insertEvent(skuId, businessId, kind, actualDelta, reservedDelta,
                stock.getActualStock(), stock.getLockStock(), reason) != 1) {
            throw new Mall4cloudException("库存流水记录失败");
        }
    }

    private StockConsumptionResult result(Map<Long, String> statuses) {
        StockConsumptionResult result = new StockConsumptionResult();
        List<StockConsumptionResult.OrderResult> orders = new ArrayList<>();
        statuses.forEach((id, status) -> orders.add(new StockConsumptionResult.OrderResult(String.valueOf(id), status)));
        result.setOrders(orders);
        return result;
    }

    private Mall4cloudException conflict(String message) { return new Mall4cloudException(message); }

    private record Reservation(Long orderId, Long spuId, Long skuId, Integer count) { }
}
