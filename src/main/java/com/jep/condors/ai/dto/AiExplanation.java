package com.jep.condors.ai.dto;

import java.util.ArrayList;
import java.util.List;

public class AiExplanation {

    private String summary;
    private String thesis;
    private List<String> primaryRisks = new ArrayList<>();
    private String recommendation;
    private Double confidence;
    private List<String> reasonCodes = new ArrayList<>();
    private String uiCommentary;

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public String getThesis() {
        return thesis;
    }

    public void setThesis(String thesis) {
        this.thesis = thesis;
    }

    public List<String> getPrimaryRisks() {
        return primaryRisks;
    }

    public void setPrimaryRisks(List<String> primaryRisks) {
        this.primaryRisks = primaryRisks;
    }

    public String getRecommendation() {
        return recommendation;
    }

    public void setRecommendation(String recommendation) {
        this.recommendation = recommendation;
    }

    public Double getConfidence() {
        return confidence;
    }

    public void setConfidence(Double confidence) {
        this.confidence = confidence;
    }

    public List<String> getReasonCodes() {
        return reasonCodes;
    }

    public void setReasonCodes(List<String> reasonCodes) {
        this.reasonCodes = reasonCodes;
    }

    public String getUiCommentary() {
        return uiCommentary;
    }

    public void setUiCommentary(String uiCommentary) {
        this.uiCommentary = uiCommentary;
    }
}