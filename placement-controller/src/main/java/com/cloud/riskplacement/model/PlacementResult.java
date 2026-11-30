package com.cloud.riskplacement.model;

import java.util.ArrayList;
import java.util.List;

public class PlacementResult {
    private PlacementStrategy strategy;
    private String appName;
    private int requestedReplicas;
    private int placedReplicas;
    private int survivingReplicas;
    private int requiredQuorum;
    private boolean quorumMet;
    private double availability;
    private double jointFailureProbability;
    private int distinctZones;
    private int distinctRacks;
    private int distinctNodes;
    private double correlatedOverlapScore;
    private double estimatedLatencyMs;
    private double resourceBalanceScore;
    private double compositeCost;
    private boolean meetsSla;
    private List<ReplicaPod> replicas = new ArrayList<>();
    private List<String> decisionTrace = new ArrayList<>();

    public PlacementStrategy getStrategy() { return strategy; }
    public void setStrategy(PlacementStrategy strategy) { this.strategy = strategy; }
    public String getAppName() { return appName; }
    public void setAppName(String appName) { this.appName = appName; }
    public int getRequestedReplicas() { return requestedReplicas; }
    public void setRequestedReplicas(int requestedReplicas) { this.requestedReplicas = requestedReplicas; }
    public int getPlacedReplicas() { return placedReplicas; }
    public void setPlacedReplicas(int placedReplicas) { this.placedReplicas = placedReplicas; }
    public int getSurvivingReplicas() { return survivingReplicas; }
    public void setSurvivingReplicas(int survivingReplicas) { this.survivingReplicas = survivingReplicas; }
    public int getRequiredQuorum() { return requiredQuorum; }
    public void setRequiredQuorum(int requiredQuorum) { this.requiredQuorum = requiredQuorum; }
    public boolean isQuorumMet() { return quorumMet; }
    public void setQuorumMet(boolean quorumMet) { this.quorumMet = quorumMet; }
    public double getAvailability() { return availability; }
    public void setAvailability(double availability) { this.availability = availability; }
    public double getJointFailureProbability() { return jointFailureProbability; }
    public void setJointFailureProbability(double jointFailureProbability) { this.jointFailureProbability = jointFailureProbability; }
    public int getDistinctZones() { return distinctZones; }
    public void setDistinctZones(int distinctZones) { this.distinctZones = distinctZones; }
    public int getDistinctRacks() { return distinctRacks; }
    public void setDistinctRacks(int distinctRacks) { this.distinctRacks = distinctRacks; }
    public int getDistinctNodes() { return distinctNodes; }
    public void setDistinctNodes(int distinctNodes) { this.distinctNodes = distinctNodes; }
    public double getCorrelatedOverlapScore() { return correlatedOverlapScore; }
    public void setCorrelatedOverlapScore(double correlatedOverlapScore) { this.correlatedOverlapScore = correlatedOverlapScore; }
    public double getEstimatedLatencyMs() { return estimatedLatencyMs; }
    public void setEstimatedLatencyMs(double estimatedLatencyMs) { this.estimatedLatencyMs = estimatedLatencyMs; }
    public double getResourceBalanceScore() { return resourceBalanceScore; }
    public void setResourceBalanceScore(double resourceBalanceScore) { this.resourceBalanceScore = resourceBalanceScore; }
    public double getCompositeCost() { return compositeCost; }
    public void setCompositeCost(double compositeCost) { this.compositeCost = compositeCost; }
    public boolean isMeetsSla() { return meetsSla; }
    public void setMeetsSla(boolean meetsSla) { this.meetsSla = meetsSla; }
    public List<ReplicaPod> getReplicas() { return replicas; }
    public void setReplicas(List<ReplicaPod> replicas) { this.replicas = replicas; }
    public List<String> getDecisionTrace() { return decisionTrace; }
    public void setDecisionTrace(List<String> decisionTrace) { this.decisionTrace = decisionTrace; }
}
