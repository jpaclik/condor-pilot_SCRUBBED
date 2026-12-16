package com.jep.condors.gex.search.stage.support;

import java.util.concurrent.atomic.AtomicInteger;

public class StageFunnel {

    public final AtomicInteger symbolsSubmitted = new AtomicInteger();

    public final AtomicInteger optionChainsNull = new AtomicInteger();
    public final AtomicInteger quoteNull = new AtomicInteger();
    public final AtomicInteger gexNull = new AtomicInteger();

    public final AtomicInteger tasksOk = new AtomicInteger();
    public final AtomicInteger tasksNull = new AtomicInteger();
    public final AtomicInteger taskExceptions = new AtomicInteger();

}