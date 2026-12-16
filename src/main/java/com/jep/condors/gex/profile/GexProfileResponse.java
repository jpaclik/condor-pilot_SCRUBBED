package com.jep.condors.gex.profile;

import java.util.List;

import com.jep.condors.data.ScoredSpread;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GexProfileResponse {
    private String symbol;
    private String expDate;
    private float currentPrice;

    private Double maxPutStrike;     // Highest kept PUT strike
    private Double minCallStrike;    // Lowest kept CALL strike
    private Double maxPainStrike;    // Strike where total OI pain is minimized
    private Double atmIv;            // Average midIv of nearest OTM put + call at capture time

    private List<ScoredSpread> rows;
}
