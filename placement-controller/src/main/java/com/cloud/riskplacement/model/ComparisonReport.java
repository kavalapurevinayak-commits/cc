package com.cloud.riskplacement.model;

public class ComparisonReport {
    private String appName;
    private WorkloadSpec spec;
    private PlacementResult naiveResult;
    private PlacementResult antiAffinityResult;
    private PlacementResult riskAwareResult;
    private double riskReductionPercent;
    private boolean liveK8sApplied;
    private String clusterMode;
    private String timestamp;

    public String getAppName() { return appName; }
    public void setAppName(String appName) { this.appName = appName; }
    public WorkloadSpec getSpec() { return spec; }
    public void setSpec(WorkloadSpec spec) { this.spec = spec; }
    public PlacementResult getNaiveResult() { return naiveResult; }
    public void setNaiveResult(PlacementResult naiveResult) { this.naiveResult = naiveResult; }
    public PlacementResult getAntiAffinityResult() { return antiAffinityResult; }
    public void setAntiAffinityResult(PlacementResult antiAffinityResult) { this.antiAffinityResult = antiAffinityResult; }
    public PlacementResult getRiskAwareResult() { return riskAwareResult; }
    public void setRiskAwareResult(PlacementResult riskAwareResult) { this.riskAwareResult = riskAwareResult; }
    public double getRiskReductionPercent() { return riskReductionPercent; }
    public void setRiskReductionPercent(double riskReductionPercent) { this.riskReductionPercent = riskReductionPercent; }
    public boolean isLiveK8sApplied() { return liveK8sApplied; }
    public void setLiveK8sApplied(boolean liveK8sApplied) { this.liveK8sApplied = liveK8sApplied; }
    public String getClusterMode() { return clusterMode; }
    public void setClusterMode(String clusterMode) { this.clusterMode = clusterMode; }
    public String getTimestamp() { return timestamp; }
    public void setTimestamp(String timestamp) { this.timestamp = timestamp; }
}
