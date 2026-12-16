package com.jep.condors.gex.maintain;

import java.time.Duration;
import java.time.Instant;

import org.springframework.stereotype.Service;

import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.service.TwilioService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class ManageTextAlerts {

    private final TwilioService twilioService;
    private final FastDefenseStateRepository stateRepository;

    /**
     * @return true if a text message was sent
     */
    public boolean sendAlert(
            String message,
            long positionId,
            FastDefenseConfig config,
            long userId
    ) {
        if (!config.isSendTextAlert()) {
            log.debug(
                    "Text alerts disabled (sendTextAlert=false), skipping alert for positionId={}",
                    positionId
            );
            return false;
        }

        Instant now = Instant.now();
        Instant lastSent = stateRepository.getLastAlertSentAt(positionId);

        // First alert for this position → always allowed
        if (lastSent == null) {
            send(message, positionId);
            stateRepository.saveLastAlertSentAt(positionId, now, userId);
            return true;
        }

        int followUpMinutes = config.getSendFollowUpTextAlerts();

        // Follow-ups disabled
        if (followUpMinutes <= 0) {
            log.debug(
                    "Follow-up alerts disabled for positionId={} (sendFollowUpTextAlerts={})",
                    positionId,
                    followUpMinutes
            );
            return false;
        }

        long minutesSinceLast = Duration.between(lastSent, now).toMinutes();

        if (minutesSinceLast < followUpMinutes) {
            log.debug(
                    "Throttling text alert for positionId={} ({} < {} minutes)",
                    positionId,
                    minutesSinceLast,
                    followUpMinutes
            );
            return false;
        }

        send(message, positionId);
        stateRepository.saveLastAlertSentAt(positionId, now, userId);
        return true;
    }

    private void send(String message, long positionId) {
        log.info(
                "Sending text alert for positionId={}: {}",
                positionId,
                message
        );
        twilioService.sendTextMessage(message);
    }
}
