package com.cloud.riskplacement.model;

public class WorkloadSpec {
    private String appName = "payment-api";
    private int replicas = 3;
    private int quorum = 1;
    private int cpuRequestMillicores = 150;
    private int memoryRequestMb = 128;
    private double slaTargetAvailability = 0.9995;
    private double riskWeight = 0.70;
    private double latencyWeight = 0.15;
    private double balanceWeight = 0.15;
    private boolean deployToKubernetes = true;

    public String getAppName() { return appName; }
    public void setAppName(String appName) { this.appName = appName; }
    public int getReplicas() { return replicas; }
    public void setReplicas(int replicas) { this.replicas = replicas; }
    public int getQuorum() { return quorum; }
    public void setQuorum(int quorum) { this.quorum = quorum; }
    public int getCpuRequestMillicores() { return cpuRequestMillicores; }
    public void setCpuRequestMillicores(int cpuRequestMillicores) { this.cpuRequestMillicores = cpuRequestMillicores; }
    public int getMemoryRequestMb() { return memoryRequestMb; }
    public void setMemoryRequestMb(int memoryRequestMb) { this.memoryRequestMb = memoryRequestMb; }
    public double getSlaTargetAvailability() { return slaTargetAvailability; }
    public void setSlaTargetAvailability(double slaTargetAvailability) { this.slaTargetAvailability = slaTargetAvailability; }
    public double getRiskWeight() { return riskWeight; }
    public void setRiskWeight(double riskWeight) { this.riskWeight = riskWeight; }
    public double getLatencyWeight() { return latencyWeight; }
    public void setLatencyWeight(double latencyWeight) { this.latencyWeight = latencyWeight; }
    public double getBalanceWeight() { return balanceWeight; }
    public void setBalanceWeight(double balanceWeight) { this.balanceWeight = balanceWeight; }
    public boolean isDeployToKubernetes() { return deployToKubernetes; }
    public void setDeployToKubernetes(boolean deployToKubernetes) { this.deployToKubernetes = deployToKubernetes; }
}
