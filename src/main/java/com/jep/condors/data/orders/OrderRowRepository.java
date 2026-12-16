package com.jep.condors.data.orders;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;


@Repository
public interface OrderRowRepository extends CrudRepository<OrderRow,Long>, JpaSpecificationExecutor<OrderRow> {
	// All rows for a user
    List<OrderRow> findByUserId(Long userId);

    // Rows for a user filtered by status
    List<OrderRow> findByUserIdAndStatus(Long userId, String status);

    // Most recent row for a user (assuming you have a timestamp field)
    Optional<OrderRow> findTopByUserIdOrderByTimestampDesc(Long userId);
}
