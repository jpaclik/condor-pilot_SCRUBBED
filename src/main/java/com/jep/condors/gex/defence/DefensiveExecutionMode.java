package com.jep.condors.gex.defence;

public enum DefensiveExecutionMode {
    MONITOR,          // no order
    PASSIVE_LIMIT,    // favorable limit, may wait
    AGGRESSIVE_LIMIT, // cross spread partially
    MARKET            // immediate exit
}

