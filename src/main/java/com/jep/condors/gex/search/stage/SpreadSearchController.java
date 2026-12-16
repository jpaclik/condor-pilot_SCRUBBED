package com.jep.condors.gex.search.stage;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.candidate.watch.WatcherGuards;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.SessionBean;
import com.jep.condors.econ.EconCalendarService;
import com.jep.condors.gex.entry.regime.MarketRegimeService;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.KnobDto;
import com.jep.condors.gex.search.stage.support.KnobProfileService;
import com.jep.condors.gex.search.stage.support.SearchKnobs;
import com.jep.condors.gex.search.stage.support.SearchProfile;
import com.jep.condors.gex.search.stage.support.SearchStageRegistry;
import com.jep.condors.gex.search.stage.support.StageInfo;
import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.condors.gex.search.stage.support.StartSearchRequest;
import com.jep.condors.gex.search.stage.support.TuningKnobService;

import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@RequestMapping("/api/search")
@RequiredArgsConstructor
@Slf4j
public class SpreadSearchController {

    private final TuningKnobService tuningKnobService;
    private final SearchStageRegistry searchStageRegistry;
    private final KnobProfileService knobProfileService;
    private final WatcherGuards watcherGuards;
    private final StagedSearchOrch stagedSearchOrch;
    private final MarketRegimeService marketRegimeService;
    private final EconCalendarService econCalendarService;
    private final SessionBean sessionBean;
    
    public record EventBadge(String name, String type, String date, long daysUntil) {}
    public record MarketBannerResponse(
            String expDate, long dte,
            Double vixSpot, String vixBucket,
            Double vix3m, Double termStructureSpread,
            List<EventBadge> events,
            String windowStatus) {}

    @GetMapping("/market-banner")
    public MarketBannerResponse getMarketBanner() {
        LocalDate today = LocalDate.now();
        LocalDate exp   = com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper.findNextMonthlyExpiration();
        long dte        = ChronoUnit.DAYS.between(today, exp);

        MarketRegimeService.VixLevel vix = marketRegimeService.getVixLevel();

        Double vix3m = vix != null ? vix.vix3m() : null;
        Double termStructureSpread = (vix != null && vix3m != null)
                ? vix.spot() - vix3m
                : null;

        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH);
        List<EventBadge> events = econCalendarService.getUpcoming(45).stream()
                .filter(e -> !e.type().equals("NFP"))
                .map(e -> new EventBadge(
                        e.name(),
                        e.type(),
                        e.date().format(fmt),
                        ChronoUnit.DAYS.between(today, e.date())))
                .toList();

        return new MarketBannerResponse(
                exp.toString(), dte,
                vix != null ? vix.spot() : null,
                vix != null ? vix.bucket() : null,
                vix3m, termStructureSpread,
                events,
                computeWindowStatus(today));
    }

    private String computeWindowStatus(LocalDate today) {
        LocalDate lastMonthly = com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper.findMostRecentMonthlyExpiration();
        LocalDate windowStart = lastMonthly.with(TemporalAdjusters.next(DayOfWeek.WEDNESDAY));
        LocalDate windowEnd   = windowStart.plusDays(6);

        if (today.isBefore(windowStart)) {
            long d = ChronoUnit.DAYS.between(today, windowStart);
            return "GEX Window starts in " + d + (d == 1 ? " day" : " days");
        }
        if (!today.isAfter(windowEnd)) {
            long day = ChronoUnit.DAYS.between(windowStart, today) + 1;
            return "GEX Window · Day " + day + " of 7";
        }

        // Use the monthly expiration closest to 40 DTE — weekly fallback is for trade
        // targeting only and should not affect the window banner.
        LocalDate nextMonthly = com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper.findClosestMonthlyExpiration(40);
        int dte = (int) ChronoUnit.DAYS.between(today, nextMonthly);
        if (dte > 45) {
            long d = dte - 45;
            return "ECON Window starts in " + d + (d == 1 ? " day" : " days");
        }
        if (dte >= 35) {
            long day = 46 - dte;
            return "ECON Window · Day " + day;
        }
        return null;
    }

    @GetMapping("/expirations")
    public List<WatcherGuards.ExpirationOption> getExpirations() {
        return watcherGuards.getAvailableExpirations();
    }

    @GetMapping(value = "/run", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> run(
            @RequestParam String expirationDate,
            @RequestParam(defaultValue = "MODERATE") String profile) {

        SearchProfile searchProfile = SearchProfile.valueOf(profile.toUpperCase());

        List<UiSpreadCandidateRow> rows = stagedSearchOrch.search(expirationDate, searchProfile);

        String body = rows.stream()
                .map(UiSpreadCandidateRow::formattedToString)
                .collect(java.util.stream.Collectors.joining("\n"));

        return ResponseEntity.ok(body);
    }

    @PostMapping("/start")
    public SearchLedger startSearch(
            HttpSession session,
            @RequestBody StartSearchRequest request) {
    	
    	log.info("START_SEARCH_REQUEST expiration={} requestedProfile={}",
    	        request.expirationDate(),
    	        request.profile());
        SearchLedger ledger = new SearchLedger();
        ledger.getSearchFunnel().clear();
        ledger.initForNewSearch();
        ledger.setAccountContext(AccountContext.from(sessionBean));

        ledger.setExpirationDate(request.expirationDate());

        LocalDate exp = LocalDate.parse(request.expirationDate());
        long dte = ChronoUnit.DAYS.between(LocalDate.now(), exp);

        ledger.setExpirationDateLdt(exp);
        ledger.setDte(dte);

        String profile = request.profile();
        if(profile == null || profile.isBlank()){
            profile = "MODERATE";
        }

        Map<String,String> profileKnobs = knobProfileService.resolveProfile(profile);
        log.info("START_SEARCH profile={} resolvedKnobCount={}", profile, profileKnobs.size());
        profileKnobs.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> log.info("PROFILE_KNOB {}={}", e.getKey(), e.getValue()));
        ledger.setKnobs(new SearchKnobs(profileKnobs));

        session.setAttribute("SEARCH_LEDGER", ledger);

        return ledger;
    }
    
    @GetMapping("/stages")
    public List<StageInfo> stages() {

        return searchStageRegistry.all().stream()
            .sorted(Comparator.comparingInt(AbstractSearchStage::stageOrder))
            .map(s -> new StageInfo(
                s.stageKey(),
                s.stageTitle(),
                s.stageOrder(),
                tuningKnobService.hasKnobs(s.stageKey())
            ))
            .toList();
    }
    
    @GetMapping("/knobs/{stageKey}")
    public List<KnobDto> getKnobs(@PathVariable String stageKey) {
        return tuningKnobService.getStageKnobs(stageKey);
    }
    
    @GetMapping("/profile/{profile}")
    public Map<String,String> getProfile(@PathVariable String profile){

        return knobProfileService.resolveProfile(profile);

    }
    
    @PostMapping("/stage/{stageKey}")
    public StageResult runStage(
            @PathVariable String stageKey,
            HttpSession session,
            @RequestBody(required = false) Map<String,Object> knobUpdates) {

        AbstractSearchStage stage = searchStageRegistry.get(stageKey);

        if (stage == null) {
            throw new IllegalArgumentException("Unknown stage: " + stageKey);
        }

        return executeStage(session, stage, knobUpdates);
    }
    
    private StageResult executeStage(
            HttpSession session,
            AbstractSearchStage stage,
            Map<String,Object> knobUpdates) {

        String stageKey = stage.stageKey();

        SearchLedger ledger = getLedger(session);

        // Apply runtime knobs (no persistence)
        if (knobUpdates != null) {

            Object knobsObj = knobUpdates.get("knobs");

            if (knobsObj instanceof Map<?,?> map) {

                Map<String,String> runtimeKnobs = map.entrySet().stream()
                        .collect(java.util.stream.Collectors.toMap(
                                e -> String.valueOf(e.getKey()),
                                e -> String.valueOf(e.getValue())
                        ));

                if (ledger.getKnobs() != null) {
                    ledger.getKnobs().override(runtimeKnobs);
                }
            }
        }

        SearchKnobs knobs = ledger.getKnobs();

        if (knobs == null) {

            Map<String,String> raw = knobProfileService.resolveProfile("MODERATE");

            Map<String,String> overrides = tuningKnobService.getStageKnobValues(stageKey);

            raw.putAll(overrides);

            knobs = new SearchKnobs(raw);

            ledger.setKnobs(knobs);
        }

        return stage.execute(ledger);
    }
    
    private SearchLedger getLedger(HttpSession session) {
        SearchLedger ledger = (SearchLedger) session.getAttribute("SEARCH_LEDGER");
        if (ledger == null) {
            throw new IllegalStateException("No active search session");
        }
        return ledger;
    }
}