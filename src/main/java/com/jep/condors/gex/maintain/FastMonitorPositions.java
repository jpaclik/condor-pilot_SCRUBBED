package com.jep.condors.gex.maintain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponseRepository;
import com.jep.condors.service.AnalyzeTastyPositions;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.service.tasty.GetOrders;
import com.jep.tw.shared.service.tasty.OrderType;
import com.jep.tw.shared.service.tasty.orders.request.Order;
import com.jep.tw.shared.service.tasty.orders.response.MultipleOrdersResponse;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class FastMonitorPositions {

	private final AnalyzeTastyPositions analyzeTastyPositions;
	private final IronCondorMonitorResponseRepository ironCondorMonitorResponseRepository;
	private final GetOrders getOrders;
	private final FastDefenseService fastDefenseService;
	private final OrderRowRepository orderRowRepository;

	private static final ZoneId ET = ZoneId.of("America/New_York");
	private static final LocalTime FAST_MARKET_START = LocalTime.of(9, 30);
	private static final LocalTime FAST_MARKET_END   = LocalTime.of(16, 0);

	public String fastScan(AccountContext ctx) {
		LocalTime etNow = ZonedDateTime.now(ET).toLocalTime();
		if (etNow.isBefore(FAST_MARKET_START) || etNow.isAfter(FAST_MARKET_END)) {
			log.debug("FAST_SCAN skipped — outside market hours (ET={})", etNow);
			return "";
		}
		return runScan(false, ctx);
	}

	public String preMarketScan(AccountContext ctx) {
		return runScan(true, ctx);
	}

	private String runScan(boolean preMarket, AccountContext ctx) {
		StringBuilder returnSB = new StringBuilder();

		List<String> pendingOrders = new ArrayList<>();
		if (ctx.isPaperMoney()) {
			for (OrderRow row : orderRowRepository.findByUserId(ctx.userId())) {
				if ("Active".equalsIgnoreCase(row.getStatus())) {
					Order o = row.getOrderObject();
					if (o != null && o.getLegs() != null && !o.getLegs().isEmpty()) {
						pendingOrders.add(o.getUnderlyingSymbol() + "_" + o.expirationDate());
					}
				}
			}
		} else {
			MultipleOrdersResponse ordersResp = getOrders.getAllOrders(OrderType.Live);
			List<Order> orderList = ordersResp.getData().getItems();
			for (Order o : orderList) {
				if ((o.isWorkingPhase() || o.isSubmissionPhase()) &&
						o.getLegs() != null && !o.getLegs().isEmpty() &&
						!o.getTimeInForce().equalsIgnoreCase("GTC")) {
					pendingOrders.add(o.getUnderlyingSymbol() + "_" + o.expirationDate());
				}
			}
		}

		List<IronCondorMonitorResponse> responses = analyzeTastyPositions.processPositions(false, ctx);

		for (IronCondorMonitorResponse icmResponse : responses) {

			if (pendingOrders.contains(icmResponse.getUnderlyingSymbol() + "_" + icmResponse.getExpDate())) {
				log.info("FAST scan skipped {} {} – pending order exists",
						icmResponse.getUnderlyingSymbol(),
						icmResponse.getExpDate());
				continue;
			}

			returnSB.append(String.format("%s - Put spread:%s    Call spread:%s \n",
					icmResponse.getUnderlyingSymbol(),
					icmResponse.getSpreadDecisionPut(),
					icmResponse.getSpreadDecisionCall()));

			if (preMarket) {
				if (icmResponse.getOverallRisk() == IronCondorMonitorResponse.RiskLevel.WARN) {
					fastDefenseService.sendPreMarketWarnAlert(icmResponse, ctx);
					if (shouldPersistFast(icmResponse)) {
						ironCondorMonitorResponseRepository.save(icmResponse);
					}
					continue;
				}
				if (icmResponse.getOverallRisk() != IronCondorMonitorResponse.RiskLevel.DANGER) {
					continue;
				}
			}

			fastDefenseService.handleFastDanger(icmResponse, durationUntilNextHalfHour(), ctx);

			if (shouldPersistFast(icmResponse)) {
				ironCondorMonitorResponseRepository.save(icmResponse);
				log.debug("FAST persist {} {} (risk={}, put={}, call={})",
						icmResponse.getUnderlyingSymbol(),
						icmResponse.getExpDate(),
						icmResponse.getOverallRisk(),
						icmResponse.getSpreadDecisionPut(),
						icmResponse.getSpreadDecisionCall());
			}
		}
		return returnSB.toString();
	}
	
	private static final Duration HEARTBEAT_INTERVAL = Duration.ofHours(14);
	private static final double DELTA_CHANGE_THRESHOLD = 0.01;
	private static final double OTM_CHANGE_THRESHOLD   = 0.5;

	private boolean shouldPersistFast(IronCondorMonitorResponse r) {
		boolean noExistingSnapshots = !ironCondorMonitorResponseRepository
				.existsByPositionIdAndExpDate(r.getPositionId(), r.getExpDate());

		if (noExistingSnapshots) {
			return true;
		}

		// Always persist terminal / action states
		if (r.isHitTargetProfit()) {
			return true;
		}
		if (startsWithAction(r.getSpreadDecisionPut()) || startsWithAction(r.getSpreadDecisionCall())) {
			return true;
		}

		// Fetch the previous row — needed for change detection and heartbeat
		Optional<IronCondorMonitorResponse> latestOpt = ironCondorMonitorResponseRepository
				.findTopByPositionIdAndExpDateOrderByCapturedAtDesc(r.getPositionId(), r.getExpDate());

		// Heartbeat: at least once per session to prove the monitor ran
		if (latestOpt.isEmpty() || Duration.between(latestOpt.get().getCapturedAt(), Instant.now()).compareTo(HEARTBEAT_INTERVAL) > 0) {
			return true;
		}

		IronCondorMonitorResponse prev = latestOpt.get();

		// Position was emergency-closed — stop overwriting with routine scan records
		if (prev.getExitTrigger() == IronCondorMonitorResponse.ExitTrigger.EMERGENCY) {
			return false;
		}

		// Risk level or edge-loss status changed
		if (r.getOverallRisk() != prev.getOverallRisk()
				|| r.getPutRisk()  != prev.getPutRisk()
				|| r.getCallRisk() != prev.getCallRisk()) {
			return true;
		}
		if (!Objects.equals(r.getEdgeLost(), prev.getEdgeLost())
				|| !Objects.equals(r.getEdgeLossSeverity(), prev.getEdgeLossSeverity())) {
			return true;
		}

		// Delta moved meaningfully (catches stale-greek breakout)
		if (Math.abs(r.getDeltaPut()  - prev.getDeltaPut())  >= DELTA_CHANGE_THRESHOLD
				|| Math.abs(r.getDeltaCall() - prev.getDeltaCall()) >= DELTA_CHANGE_THRESHOLD) {
			return true;
		}

		// OTM% moved meaningfully (price moving toward the short strike)
		if (Math.abs(r.getOtmPercentPut()  - prev.getOtmPercentPut())  >= OTM_CHANGE_THRESHOLD
				|| Math.abs(r.getOtmPercentCall() - prev.getOtmPercentCall()) >= OTM_CHANGE_THRESHOLD) {
			return true;
		}

		// Gamma accelerating
		final double GAMMA_CHANGE_THRESHOLD = 0.05;
		if (Math.abs(r.getGammaChangeCall()) >= GAMMA_CHANGE_THRESHOLD
				|| Math.abs(r.getGammaChangePut()) >= GAMMA_CHANGE_THRESHOLD) {
			return true;
		}

		return false;
	}

	private boolean startsWithAction(String decision) {
	    if (decision == null) {
	        return false;
	    }
	    return decision.startsWith("ROLL")
	        || decision.startsWith("CLOSE")
	        || decision.startsWith("PROFIT_TARGET");
	}
	
	
	private Duration durationUntilNextHalfHour() {

	    LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
	    int minute = now.getMinute();

	    LocalDateTime next;

	    if (minute < 30) {
	        // Next is HH:30
	        next = now.withMinute(30).withSecond(0).withNano(0);
	    } else {
	        // Next is (HH+1):00
	        next = now.plusHours(1)
	                  .withMinute(0)
	                  .withSecond(0)
	                  .withNano(0);
	    }

	    return Duration.between(now, next);
	}
}
