package com.jep.condors.ai.dto;

import java.util.ArrayList;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiCandidateSnapshot {

    private String symbol;
    private String asOf;
    private Double underlyingPrice;
    private Integer dte;

    private String spreadType;
    private Double credit;
    private Integer width;
    private Double pop;

    private Double shortPutStrike;
    private Double shortCallStrike;
    private Double shortPutDelta;
    private Double shortCallDelta;

    private Double ivr;

    private String marketRegime;
    private AiGexSummary gex;
    private AiTechSummary tech;

    private List<String> riskFlags = new ArrayList<>();
}