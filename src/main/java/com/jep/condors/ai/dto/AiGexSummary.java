package com.jep.condors.ai.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiGexSummary {

    private String bias;
    private String dominantWallSide;
    private Double putWall;
    private Double callWall;
    private Double distanceToPutWallPct;
    private Double distanceToCallWallPct;
    private Integer clusterCount;
    private String wallConfidence;

 }