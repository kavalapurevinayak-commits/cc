package com.cloud.riskplacement.model;

public enum PlacementStrategy {
    NAIVE_BINPACK("Naive Bin-Pack", "naive"),
    BASIC_ANTI_AFFINITY("Basic Anti-Affinity", "anti-affinity"),
    RISK_AWARE("Risk-Aware HA", "risk-aware");

    private final String displayName;
    private final String labelValue;

    PlacementStrategy(String displayName, String labelValue) {
        this.displayName = displayName;
        this.labelValue = labelValue;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getLabelValue() {
        return labelValue;
    }
}
