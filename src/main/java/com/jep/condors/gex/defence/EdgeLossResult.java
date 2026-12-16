package com.jep.condors.gex.defence;

public record EdgeLossResult(
        boolean edgeLost,
        EdgeLossSeverity severity,
        String reason
) {
    public static EdgeLossResult ok() {
        return new EdgeLossResult(false, EdgeLossSeverity.WARNING, "EDGE_OK");
    }

    public static EdgeLossResult lost(EdgeLossSeverity severity, String reason) {
        return new EdgeLossResult(true, severity, reason);
    }
}
