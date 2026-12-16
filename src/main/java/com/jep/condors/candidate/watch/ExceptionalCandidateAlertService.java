package com.jep.condors.candidate.watch;

import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.preferences.PrefKeys;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.condors.service.TwilioService;
import com.jep.condors.versioning.CondorLogicVersions;
import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class ExceptionalCandidateAlertService {

    private final TwilioService twilioService;
    private final AlertLatch alertLatch;
    private final ExceptionalCandidateAlertRepository alertRepository;
    private final UserPreferencesService prefsService;

    public void alert(List<ExceptionalCandidate> candidates, AccountContext ctx) {

        for (ExceptionalCandidate c : candidates) {

            AlertKey key = new AlertKey(
                    c.symbol(),
                    c.strategy()
            );

            // Always persist the alert record for this account.
            alertRepository.save(
                    ExceptionalCandidateAlertEntity.builder()
                            .userId(ctx.userId())
                            .entryCandidateSnapshotId(c.entryCandidateSnapshotId())
                            .symbol(c.symbol())
                            .strategy(c.strategy())
                            .rawCompositeScore(c.rawScore())
                            .boostedScore(c.normalizedComposite())
                            .persistenceCount(c.persistenceCount())
                            .requiredPersistence(c.requiredPersistence())
                            .firstSeenAt(c.firstSeen())
                            .lastSeenAt(c.lastSeen())
                            .alertedAt(Instant.now())
                            .dteAtAlert(c.dte())
                            .systemVersion(CondorLogicVersions.LOGIC_VERSION)
                            .alertVersion("V2")
                            .build()
            );

            // Twilio fires once per opportunity — latch is shared across accounts. Skip the latch
            // entirely when texts are disabled for this account so the other account can still fire.
            boolean textEnabled = prefsService.getBoolean(ctx.userId(), PrefKeys.EXCEPTIONAL_CANDIDATE_TEXT_ENABLED, true);
            if (!textEnabled) {
                log.debug("WATCHER_ALERT_TEXT_DISABLED symbol={} strategy={} account={}", c.symbol(), c.strategy(), ctx.isPaperMoney() ? "PAPER" : "LIVE");
            } else if (alertLatch.tryLatch(key)) {
                String msg = format(c, ctx);
                log.info("WATCHER_ALERT {}", msg);
                twilioService.sendTextMessage(msg);
            } else {
                log.debug("WATCHER_ALERT_SUPPRESSED symbol={} strategy={} account={}", c.symbol(), c.strategy(), ctx.isPaperMoney() ? "PAPER" : "LIVE");
            }
        }
    }

    private String format(ExceptionalCandidate c, AccountContext ctx) {
        String prefix = ctx.isPaperMoney() ? "[PAPER]" : "[LIVE]";
        String strikePart = c.strikes() != null ? " " + c.strikes() : "";
        return String.format(
                "%s %s %s%s | score=%.3f | persistence=%d | firstSeen=%s",
                prefix,
                c.symbol(),
                c.strategy(),
                strikePart,
                c.normalizedComposite(),
                c.persistenceCount(),
                c.firstSeen()
        );
    }
}
