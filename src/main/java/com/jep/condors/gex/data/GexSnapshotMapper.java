package com.jep.condors.gex.data;

import java.util.ArrayList;
import java.util.List;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.profile.GexProfileResponse;

public final class GexSnapshotMapper {

    private GexSnapshotMapper() { }

    // Entity -> DTO (for adapter / UI / logic)
    public static GexProfileResponse toDto(GexProfileSnapshotEntity entity) {
        if (entity == null) {
            return null;
        }

        GexProfileResponse dto = new GexProfileResponse();
        dto.setSymbol(entity.getSymbol());
        dto.setExpDate(entity.getExpDate());
        dto.setCurrentPrice((float) entity.getCurrentPrice());
        dto.setMaxPutStrike(entity.getMaxPutStrike());
        dto.setMinCallStrike(entity.getMinCallStrike());
        dto.setMaxPainStrike(entity.getMaxPainStrike());
        dto.setAtmIv(entity.getAtmIv());

        List<ScoredSpread> rows = new ArrayList<>();
        if (entity.getRows() != null) {
            for (GexProfileRowEntity rowEntity : entity.getRows()) {
                if (rowEntity == null) {
                    continue;
                }
                ScoredSpread s = new ScoredSpread();
                s.setSide(rowEntity.getSide());
                s.setSideOrder(rowEntity.getSideOrder());
                s.setShortStrike((float) rowEntity.getShortStrike());
                s.setShortDelta((float) rowEntity.getShortDelta());
                s.setGexSigned(rowEntity.getGexSigned());
                s.setGexScore(rowEntity.getGexScore());
                rows.add(s);
            }
        }
        dto.setRows(rows);

        return dto;
    }

    // DTO -> Entity (for persisting a new snapshot)
    public static GexProfileSnapshotEntity toEntity(GexProfileResponse dto) {
        if (dto == null) {
            return null;
        }

        GexProfileSnapshotEntity.GexProfileSnapshotEntityBuilder builder =
                GexProfileSnapshotEntity.builder()
                        .symbol(dto.getSymbol())
                        .expDate(dto.getExpDate())
                        .currentPrice(dto.getCurrentPrice())
                        .maxPutStrike(dto.getMaxPutStrike())
                        .minCallStrike(dto.getMinCallStrike())
                        .maxPainStrike(dto.getMaxPainStrike())
                        .atmIv(dto.getAtmIv());

        GexProfileSnapshotEntity entity = builder.build();

        if (dto.getRows() != null) {
            for (ScoredSpread s : dto.getRows()) {
                if (s == null) {
                    continue;
                }
                GexProfileRowEntity row = GexProfileRowEntity.builder()
                        .snapshot(entity)
                        .side(s.getSide())
                        .sideOrder(s.getSideOrder())
                        .shortStrike(s.getShortStrike())
                        .shortDelta(s.getShortDelta())
                        .gexSigned(s.getGexSigned())
                        .gexScore(s.getGexScore())
                        .build();
                entity.getRows().add(row);
            }
        }

        return entity;
    }
}

