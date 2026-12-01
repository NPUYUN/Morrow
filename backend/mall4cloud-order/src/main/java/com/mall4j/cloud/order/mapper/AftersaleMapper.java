package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.order.model.AftersaleEntity;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import com.mall4j.cloud.order.model.AftersaleFileEntity;
import com.mall4j.cloud.order.model.AftersaleItemEntity;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface AftersaleMapper {
    int insertApplication(@Param("application") AftersaleEntity application);
    int insertItems(@Param("items") List<AftersaleItemEntity> items);
    int insertFiles(@Param("files") List<AftersaleFileEntity> files);
    int insertReservations(@Param("items") List<AftersaleItemEntity> items);
    int insertEvent(@Param("event") AftersaleEventEntity event);
    AftersaleEntity getOwned(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId);
    AftersaleEntity lockOwned(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId);
    List<AftersaleItemEntity> listItems(@Param("aftersaleIds") List<Long> aftersaleIds,
                                       @Param("userId") Long userId);
    List<AftersaleFileEntity> listFiles(@Param("aftersaleIds") List<Long> aftersaleIds,
                                       @Param("userId") Long userId);
    List<AftersaleEventEntity> listEvents(@Param("aftersaleIds") List<Long> aftersaleIds);
    long countOwned(@Param("userId") Long userId, @Param("status") String status);
    List<AftersaleEntity> pageOwned(@Param("userId") Long userId, @Param("status") String status,
                                    @Param("offset") long offset, @Param("pageSize") int pageSize);
    boolean hasUnresolvedRefund(@Param("aftersaleId") Long aftersaleId);
    int countReserved(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId);
    int closePending(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId,
                     @Param("version") Integer version);
    int releaseReservations(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId);
}
