package com.jep.condors.gex.search.stage;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jep.condors.analytics.run.SearchRunRecordEntity;
import com.jep.condors.analytics.run.SearchRunRecordRepository;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.KnobProfileService;
import com.jep.condors.gex.search.stage.support.SearchKnobs;
import com.jep.condors.gex.search.stage.support.SearchProfile;
import com.jep.condors.gex.search.stage.support.SearchStageRegistry;
import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.condors.versioning.CondorLogicVersions;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Programmatic orchestrator for the staged spread search pipeline.
 *
 * Runs all registered stages in {@link AbstractSearchStage#stageOrder()} sequence
 * against a fresh {@link SearchLedger}, using the specified {@link SearchProfile}
 * to resolve knob values.
 *
 * Intended for use by scheduled/background callers (e.g. ExceptionalCandidateScheduler)
 * that cannot participate in an HTTP session. The UI client-driven flow continues to
 * use {@link SpreadSearchController} which calls stages individually via session state.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class StagedSearchOrch {

    private final SearchStageRegistry stageRegistry;
    private final KnobProfileService knobProfileService;
    private final SearchRunRecordRepository searchRunRecordRepository;
    private final ObjectMapper objectMapper;

    public List<UiSpreadCandidateRow> search(String expirationDate, SearchProfile profile) {

        SearchLedger ledger = new SearchLedger();

        LocalDate exp = LocalDate.parse(expirationDate);
        long dte = ChronoUnit.DAYS.between(LocalDate.now(), exp);

        ledger.setExpirationDate(expirationDate);
        ledger.setExpirationDateLdt(exp);
        ledger.setDte(dte);

        Map<String, String> profileKnobs = knobProfileService.resolveProfile(profile.profileName());
        ledger.setKnobs(new SearchKnobs(profileKnobs));

        log.info("STAGED_SEARCH_ORCH start exp={} dte={} profile={}", expirationDate, dte, profile);

        List<AbstractSearchStage> stages = stageRegistry.all().stream()
                .sorted(Comparator.comparingInt(AbstractSearchStage::stageOrder))
                .toList();

        for (AbstractSearchStage stage : stages) {

            StageResult result = stage.execute(ledger);

            if (result.isFailed()) {
                log.warn("STAGED_SEARCH_ORCH aborting: stage={} summary={}",
                        stage.stageKey(), result.getSummary());
                break;
            }
        }

        List<UiSpreadCandidateRow> rows = ledger.getUiRows();
        int count = rows == null ? 0 : rows.size();

        log.info("STAGED_SEARCH_ORCH complete exp={} profile={} results={}", expirationDate, profile, count);

        persistRunRecord(exp, profile, ledger.getKnobs(), count);

        return rows == null ? List.of() : rows;
    }

    private void persistRunRecord(LocalDate exp, SearchProfile profile, SearchKnobs knobs, int candidateCount) {
        SearchRunRecordEntity record = new SearchRunRecordEntity();
        record.setRanAt(Instant.now());
        record.setProfile(profile.profileName());
        record.setExpirationDate(exp);
        record.setLogicVersion(CondorLogicVersions.LOGIC_VERSION);
        record.setCandidateCount(candidateCount);
        try {
            record.setKnobsJson(objectMapper.writeValueAsString(knobs.getResolvedSnapshot()));
        } catch (JsonProcessingException e) {
            log.warn("STAGED_SEARCH_ORCH failed to serialize knob snapshot: {}", e.getMessage());
        }
        searchRunRecordRepository.save(record);
    }
}
