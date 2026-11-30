package com.cloud.riskplacement.model;

public class ClusterNode {
    private String name;
    private String alias;
    private String zone;
    private String rack;
    private String powerDomain;
    private String hardwareTier;
    private double baseNodeFailureProb;
    private double effectiveFailureProb;
    private int cpuCapacityMillicores;
    private int cpuUsedMillicores;
    private int memoryCapacityMb;
    private int memoryUsedMb;
    private boolean healthy;
    private boolean cordoned;
    private boolean faultInjected;
    private String faultReason;

    public ClusterNode() {}

    public ClusterNode(String name, String alias, String zone, String rack, String powerDomain,
                       String hardwareTier, double baseNodeFailureProb,
                       int cpuCapacityMillicores, int memoryCapacityMb) {
        this.name = name;
        this.alias = alias;
        this.zone = zone;
        this.rack = rack;
        this.powerDomain = powerDomain;
        this.hardwareTier = hardwareTier;
        this.baseNodeFailureProb = baseNodeFailureProb;
        this.effectiveFailureProb = baseNodeFailureProb;
        this.cpuCapacityMillicores = cpuCapacityMillicores;
        this.memoryCapacityMb = memoryCapacityMb;
        this.healthy = true;
    }

    public int getAvailableCpuMillicores() {
        return Math.max(0, cpuCapacityMillicores - cpuUsedMillicores);
    }

    public int getAvailableMemoryMb() {
        return Math.max(0, memoryCapacityMb - memoryUsedMb);
    }

    public double getCpuUtilization() {
        return cpuCapacityMillicores == 0 ? 1.0 : (double) cpuUsedMillicores / cpuCapacityMillicores;
    }

    public double getMemoryUtilization() {
        return memoryCapacityMb == 0 ? 1.0 : (double) memoryUsedMb / memoryCapacityMb;
    }

    public boolean canFit(int cpuRequest, int memoryRequest) {
        return healthy && !cordoned
                && getAvailableCpuMillicores() >= cpuRequest
                && getAvailableMemoryMb() >= memoryRequest;
    }

    public ClusterNode copy() {
        ClusterNode c = new ClusterNode();
        c.name = this.name;
        c.alias = this.alias;
        c.zone = this.zone;
        c.rack = this.rack;
        c.powerDomain = this.powerDomain;
        c.hardwareTier = this.hardwareTier;
        c.baseNodeFailureProb = this.baseNodeFailureProb;
        c.effectiveFailureProb = this.effectiveFailureProb;
        c.cpuCapacityMillicores = this.cpuCapacityMillicores;
        c.cpuUsedMillicores = this.cpuUsedMillicores;
        c.memoryCapacityMb = this.memoryCapacityMb;
        c.memoryUsedMb = this.memoryUsedMb;
        c.healthy = this.healthy;
        c.cordoned = this.cordoned;
        c.faultInjected = this.faultInjected;
        c.faultReason = this.faultReason;
        return c;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getAlias() { return alias; }
    public void setAlias(String alias) { this.alias = alias; }
    public String getZone() { return zone; }
    public void setZone(String zone) { this.zone = zone; }
    public String getRack() { return rack; }
    public void setRack(String rack) { this.rack = rack; }
    public String getPowerDomain() { return powerDomain; }
    public void setPowerDomain(String powerDomain) { this.powerDomain = powerDomain; }
    public String getHardwareTier() { return hardwareTier; }
    public void setHardwareTier(String hardwareTier) { this.hardwareTier = hardwareTier; }
    public double getBaseNodeFailureProb() { return baseNodeFailureProb; }
    public void setBaseNodeFailureProb(double baseNodeFailureProb) { this.baseNodeFailureProb = baseNodeFailureProb; }
    public double getEffectiveFailureProb() { return effectiveFailureProb; }
    public void setEffectiveFailureProb(double effectiveFailureProb) { this.effectiveFailureProb = effectiveFailureProb; }
    public int getCpuCapacityMillicores() { return cpuCapacityMillicores; }
    public void setCpuCapacityMillicores(int cpuCapacityMillicores) { this.cpuCapacityMillicores = cpuCapacityMillicores; }
    public int getCpuUsedMillicores() { return cpuUsedMillicores; }
    public void setCpuUsedMillicores(int cpuUsedMillicores) { this.cpuUsedMillicores = cpuUsedMillicores; }
    public int getMemoryCapacityMb() { return memoryCapacityMb; }
    public void setMemoryCapacityMb(int memoryCapacityMb) { this.memoryCapacityMb = memoryCapacityMb; }
    public int getMemoryUsedMb() { return memoryUsedMb; }
    public void setMemoryUsedMb(int memoryUsedMb) { this.memoryUsedMb = memoryUsedMb; }
    public boolean isHealthy() { return healthy; }
    public void setHealthy(boolean healthy) { this.healthy = healthy; }
    public boolean isCordoned() { return cordoned; }
    public void setCordoned(boolean cordoned) { this.cordoned = cordoned; }
    public boolean isFaultInjected() { return faultInjected; }
    public void setFaultInjected(boolean faultInjected) { this.faultInjected = faultInjected; }
    public String getFaultReason() { return faultReason; }
    public void setFaultReason(String faultReason) { this.faultReason = faultReason; }
}
