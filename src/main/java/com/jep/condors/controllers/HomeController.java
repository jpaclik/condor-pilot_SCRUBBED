package com.jep.condors.controllers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jep.condors.analytics.learning.scan.ScanCandidatesForLearningService;
import com.jep.condors.analytics.outcome.postprocess.PositionOutcomePostProcessorImpl;
import com.jep.condors.bot.BotEntity;
import com.jep.condors.bot.BotRepository;
import com.jep.condors.candidate.watch.ExceptionalCandidateScheduler;
import com.jep.condors.data.ProdPositionsClosedRow;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.ProcessTastyOrderTxs;
import com.jep.condors.gex.maintain.EmergencyCloseService;
import com.jep.condors.service.GenerateOpenPositionsTableData;
import com.jep.condors.user.UserProfileEntity;
import com.jep.condors.user.UserProfileRepository;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.SessionBean;
import com.jep.condors.service.GenerateOrderTxTableRows;
import com.jep.condors.service.ProdClosedPositionsService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "condor.scheduling.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class HomeController {

	private final GenerateOrderTxTableRows generatePositionDetailsData;
	private final ProcessTastyOrderTxs pollPositionDetails;
	private final ProdClosedPositionsService prodClosedPositionsService;
	private final PositionOutcomePostProcessorImpl positionOutcomePostProcessor;
	private final ExceptionalCandidateScheduler exceptionalCandidateScheduler;
	private final ScanCandidatesForLearningService scanCandidatesForLearningService;
	private final GenerateOpenPositionsTableData generateOpenPositionsTableData;
	private final EmergencyCloseService emergencyCloseService;
	private final SessionBean sessionBean;
	private final BotRepository botRepository;
	private final UserProfileRepository userProfileRepository;
	private final ObjectMapper objectMapper;

	// ── Auth helpers ────────────────────────────────────────────────────────

	/**
	 * Resolves and validates a requested userId param.
	 * null → session user; session userId → allowed;
	 * bot userId owned by session user → allowed; anything else → 403.
	 */
	private long resolveUserId(Long requested) {
		if (requested == null) return sessionBean.getUserId();
		if (requested == sessionBean.getUserId()) return requested;

		long botId = requested - BotEntity.BOT_USER_ID_BASE;
		if (botId < 1) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid userId");

		BotEntity bot = botRepository.findById(botId)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Bot not found"));

		UserProfileEntity profile = userProfileRepository
				.findByLiveAccountNumber((int) sessionBean.getUserId())
				.or(() -> userProfileRepository.findByPaperAccountNumber((int) sessionBean.getUserId()))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Profile not found"));

		if (!bot.getUserProfileId().equals(profile.getId())) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bot not owned by session user");
		}
		return requested;
	}

	/** Returns all active bots owned by the session user's profile. */
	private List<BotEntity> resolveSessionUserBots() {
		UserProfileEntity profile = userProfileRepository
				.findByLiveAccountNumber((int) sessionBean.getUserId())
				.or(() -> userProfileRepository.findByPaperAccountNumber((int) sessionBean.getUserId()))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Profile not found"));
		return botRepository.findByUserProfileId(profile.getId()).stream()
				.filter(BotEntity::isActive)
				.toList();
	}

	// ── Open positions ────────────────────────────────────────────────────

	@GetMapping("/get-positions-dashboard-data")
	public String getPositionsDashboardData(@RequestParam(required = false) Long userId) {
		long uid = resolveUserId(userId);
		AccountContext ctx = uid >= BotEntity.BOT_USER_ID_BASE
				? new AccountContext(uid, true)
				: AccountContext.from(sessionBean);
		return generateOpenPositionsTableData.generate(uid, ctx);
	}

	@GetMapping("/get-portfolio-summary")
	public String getPortfolioSummary(@RequestParam(required = false) Long userId) {
		long uid = resolveUserId(userId);
		AccountContext ctx = uid >= BotEntity.BOT_USER_ID_BASE
				? new AccountContext(uid, true)
				: AccountContext.from(sessionBean);
		return generateOpenPositionsTableData.generateSummary(uid, ctx);
	}

	@GetMapping(value = "/get-positions-dashboard-data/all-bots", produces = MediaType.APPLICATION_JSON_VALUE)
	public String getAllBotsPositionsDashboard() throws Exception {
		List<BotEntity> bots = resolveSessionUserBots();
		List<Map<String, Object>> merged = new ArrayList<>();
		for (BotEntity bot : bots) {
			AccountContext ctx = new AccountContext(bot.userId(), true);
			String json = generateOpenPositionsTableData.generate(bot.userId(), ctx);
			if (json == null || json.equals("[]")) continue;
			List<Map<String, Object>> rows = objectMapper.readValue(json, new TypeReference<>() {});
			for (Map<String, Object> row : rows) {
				row.put("botName", bot.getName());
				merged.add(row);
			}
		}
		return objectMapper.writeValueAsString(merged);
	}

	@PostMapping("/emergency/close")
	public String emergencyClose(@RequestParam String side) {
	    try {
	        EmergencyCloseService.CloseSide closeSide =
	                EmergencyCloseService.CloseSide.valueOf(side.toUpperCase());
	        EmergencyCloseService.EmergencyCloseResult result = emergencyCloseService.closeAll(closeSide);
	        return new com.fasterxml.jackson.databind.ObjectMapper()
	                .writeValueAsString(java.util.Map.of(
	                        "submitted", result.submitted(),
	                        "symbols",   result.symbols()
	                ));
	    } catch (Exception e) {
	        log.error("Emergency close failed", e);
	        return "{\"error\":\"" + e.getMessage() + "\"}";
	    }
	}

	@GetMapping(value = "/get-position-details", produces = MediaType.APPLICATION_JSON_VALUE)
	public String getPositionDetails(
	        @RequestParam String symbol,
	        @RequestParam String expDate,
	        @RequestParam(required = false) Long userId) {
	    long uid = resolveUserId(userId);
	    return generatePositionDetailsData.generate(uid, symbol, expDate);
	}

	// ── Closed positions ──────────────────────────────────────────────────

	@GetMapping(value = "/get-positions-closed-data", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<String> getPositionsClosedData(@RequestParam(required = false) Long userId) {
		long uid = resolveUserId(userId);
		List<ProdPositionsClosedRow> rows = prodClosedPositionsService.generateTableRows(uid);
		String jsonString = null;
		try {
			jsonString = new ObjectMapper().writeValueAsString(rows);
		} catch (JsonProcessingException e) {
			e.printStackTrace();
		}
		return new ResponseEntity<>(jsonString, new HttpHeaders(), HttpStatus.OK);
	}

	@GetMapping(value = "/get-positions-closed-data/all-bots", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<String> getAllBotsClosedData() {
		List<BotEntity> bots = resolveSessionUserBots();
		List<Map<String, Object>> merged = new ArrayList<>();
		for (BotEntity bot : bots) {
			List<ProdPositionsClosedRow> rows = prodClosedPositionsService.generateTableRows(bot.userId());
			for (ProdPositionsClosedRow row : rows) {
				try {
					Map<String, Object> rowMap = objectMapper.convertValue(row, new TypeReference<>() {});
					rowMap.put("botName", bot.getName());
					merged.add(rowMap);
				} catch (Exception e) {
					log.warn("Failed to convert closed row for bot {}: {}", bot.getName(), e.getMessage());
				}
			}
		}
		try {
			return new ResponseEntity<>(objectMapper.writeValueAsString(merged), new HttpHeaders(), HttpStatus.OK);
		} catch (JsonProcessingException e) {
			return new ResponseEntity<>("[]", new HttpHeaders(), HttpStatus.OK);
		}
	}

	@GetMapping(value = "/get-positions-closed-details/{positionId}", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<String> getClosedPositionDetails( @PathVariable String positionId ) {
		int pid = Integer.parseInt(positionId);
		OrderTxsContainer positionContainer = prodClosedPositionsService.generateClosedPositionDetails( pid );
		if( positionContainer == null ) {
			// Live lookup missed — the row may belong to one of the session user's bots
			// (per-bot tab or All Bots tab, which mixes multiple bot userIds). Search owned bots.
			for( BotEntity bot : resolveSessionUserBots() ) {
				positionContainer = prodClosedPositionsService.generateClosedPositionDetails( pid, bot.userId() );
				if( positionContainer != null ) break;
			}
		}
		if( positionContainer != null ) {
			String jsonString = null;
			try {
				ObjectMapper mapper = new ObjectMapper()
				        .registerModule(new JavaTimeModule())
				        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
				jsonString = mapper.writeValueAsString( positionContainer.getOrderTxTableRows());
			} catch (JsonProcessingException e) {
				e.printStackTrace();
			}
			return new ResponseEntity<>(jsonString, new HttpHeaders(), HttpStatus.OK);
		} else {
			log.error("Could not find closed position ID {} for session user or any owned bot", pid);
			return new ResponseEntity<>("", new HttpHeaders(), HttpStatus.NOT_FOUND);
		}
	}

	// ── Test endpoints called from Postman ───────────────────────────────

	@GetMapping("/poll-position-details")
	public String pollPositionDetails() {
	    pollPositionDetails.process(AccountContext.from(sessionBean));
	    return "OK";
	}

	@GetMapping("/post-process-position/{positionId}")
	public String postProcessPosition( @PathVariable String positionId ) {
		positionOutcomePostProcessor.postProcess( Long.parseLong(positionId));
	    return "OK";
	}

	@GetMapping("/post-process-all-positions")
	public String postProcessAllPositions() {
		positionOutcomePostProcessor.postProcessAllUnprocessed(sessionBean.getUserId());
	    return "OK";
	}

	@GetMapping("/get-exceptional-candidates")
	public String getExceptionalCandidtaes() {
		exceptionalCandidateScheduler.testRun();
	    return "OK";
	}

	@GetMapping("/scan-candidates-learning")
	public String scanCandidatesLearning() {
		scanCandidatesForLearningService.scan();
	    return "OK";
	}
}
