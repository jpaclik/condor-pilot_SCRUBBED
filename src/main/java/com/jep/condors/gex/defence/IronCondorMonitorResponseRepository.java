package com.jep.condors.gex.defence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;


@Repository
public interface IronCondorMonitorResponseRepository extends CrudRepository<IronCondorMonitorResponse,Long>, JpaSpecificationExecutor<IronCondorMonitorResponse> {
	
	List<IronCondorMonitorResponse> findByPositionIdOrderByCapturedAtAsc(long positionId);
	IronCondorMonitorResponse findTopByPositionIdOrderByCapturedAtDesc(long positionId);
	Optional<IronCondorMonitorResponse> findTopByPositionIdAndExitTriggerOrderByCapturedAtDesc(long positionId, IronCondorMonitorResponse.ExitTrigger exitTrigger);
	boolean existsByPositionIdAndExpDate(int positionId, String expDate);
	Optional<IronCondorMonitorResponse> findTopByPositionIdAndExpDateOrderByCapturedAtDesc(long positionId, String expDate);


}
