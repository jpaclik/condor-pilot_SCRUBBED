package com.jep.condors.candidate.watch;

import java.time.Instant;

public record ExceptionalCandidate(
        String symbol,
        String strategy,
        double normalizedComposite,
        double rawScore,
        int persistenceCount,
        int requiredPersistence,
        int dte,
        Instant firstSeen,
        Instant lastSeen,
        long entryCandidateSnapshotId,
        String strikes
) {}
