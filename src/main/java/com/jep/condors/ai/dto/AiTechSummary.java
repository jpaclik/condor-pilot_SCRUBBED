package com.jep.condors.ai.dto;

public class AiTechSummary {

    private Double rsi14;
    private Double sma30VsPricePct;
    private Double sma200VsPricePct;
    private String atrBucket;
    private String ivrBucket;

    public Double getRsi14() {
        return rsi14;
    }

    public void setRsi14(Double rsi14) {
        this.rsi14 = rsi14;
    }

    public Double getSma30VsPricePct() {
        return sma30VsPricePct;
    }

    public void setSma30VsPricePct(Double sma30VsPricePct) {
        this.sma30VsPricePct = sma30VsPricePct;
    }

    public Double getSma200VsPricePct() {
        return sma200VsPricePct;
    }

    public void setSma200VsPricePct(Double sma200VsPricePct) {
        this.sma200VsPricePct = sma200VsPricePct;
    }

    public String getAtrBucket() {
        return atrBucket;
    }

    public void setAtrBucket(String atrBucket) {
        this.atrBucket = atrBucket;
    }

    public String getIvrBucket() {
        return ivrBucket;
    }

    public void setIvrBucket(String ivrBucket) {
        this.ivrBucket = ivrBucket;
    }
}