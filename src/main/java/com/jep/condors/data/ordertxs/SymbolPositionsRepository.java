package com.jep.condors.data.ordertxs;

import java.util.List;
import java.util.Set;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface SymbolPositionsRepository extends CrudRepository<SymbolPositions, Long>, JpaSpecificationExecutor<SymbolPositions> {

    @EntityGraph(attributePaths = "positionContainers")
    List<SymbolPositions> findByUserId(long userId);

    @EntityGraph(attributePaths = "positionContainers")
    List<SymbolPositions> findByUserIdAndSymbol(long userId, String symbol);

    @Query(value = "SELECT COUNT(*) FROM order_txs_container WHERE user_id = :userId AND status = 'Open'", nativeQuery = true)
    int countOpenContainersByUserId(@Param("userId") long userId);

    @Query(value = "SELECT DISTINCT symbol FROM order_txs_container WHERE user_id = :userId AND status = 'Open'", nativeQuery = true)
    Set<String> findOpenSymbolsByUserId(@Param("userId") long userId);
}
