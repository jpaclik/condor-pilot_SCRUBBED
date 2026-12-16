package com.jep.condors.data.ordertxs;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderTxsContainerRepository
        extends JpaRepository<OrderTxsContainer, Long> {

    /**
     * Find the transaction container for a position.
     * There should be exactly one per positionId.
     */
    Optional<OrderTxsContainer> findByPositionId(int positionId);

    List<OrderTxsContainer> findByUserId(long userId);

    List<OrderTxsContainer> findByUserIdAndStatus(long userId, String status);
}
