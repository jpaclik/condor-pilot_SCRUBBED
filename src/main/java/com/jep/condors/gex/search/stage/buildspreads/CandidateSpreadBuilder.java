package com.jep.condors.gex.search.stage.buildspreads;

import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.profile.GexProfileResponse;
import com.jep.condors.gex.profile.GexProfileService;
import com.jep.condors.gex.search.OptionChainFilter;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class CandidateSpreadBuilder {

    private final GexProfileService gexProfileService;
    private final OptionChainFilter optionChainFilter;

    public List<ScoredSpread> build(
            String symbol,
            String expirationDate,
            OptionChainsResponse optionChains,
            double spot
    ) {
        GexProfileResponse profile = gexProfileService.generateGexProfile(symbol, expirationDate);

        if (profile == null || profile.getRows() == null) {
            return List.of();
        }

        List<ScoredSpread> candidates = profile.getRows();

        return optionChainFilter.filterAndAttachLongLegs(
                symbol,
                candidates,
                optionChains,
                spot
        );
    }
}
