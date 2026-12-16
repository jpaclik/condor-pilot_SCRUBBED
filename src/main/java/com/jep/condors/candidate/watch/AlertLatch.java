package com.jep.condors.candidate.watch;

public interface AlertLatch {

    /** Atomically checks the latch and sets it if open. Returns true if the caller should send the alert. */
    boolean tryLatch(AlertKey key);

    void reset(AlertKey key);

    void resetAll(); // optional (market close / regime flip)
}

