package com.cloud.riskplacement.model;

public class ReplicaPod {
    private String podName;
    private String appName;
    private PlacementStrategy strategy;
    private String nodeName;
    private String nodeAlias;
    private String zone;
    private String rack;
    private String powerDomain;
    private String status;
    private boolean alive;
    private int cpuRequestMillicores;
    private int memoryRequestMb;

    public String getPodName() { return podName; }
    public void setPodName(String podName) { this.podName = podName; }
    public String getAppName() { return appName; }
    public void setAppName(String appName) { this.appName = appName; }
    public PlacementStrategy getStrategy() { return strategy; }
    public void setStrategy(PlacementStrategy strategy) { this.strategy = strategy; }
    public String getNodeName() { return nodeName; }
    public void setNodeName(String nodeName) { this.nodeName = nodeName; }
    public String getNodeAlias() { return nodeAlias; }
    public void setNodeAlias(String nodeAlias) { this.nodeAlias = nodeAlias; }
    public String getZone() { return zone; }
    public void setZone(String zone) { this.zone = zone; }
    public String getRack() { return rack; }
    public void setRack(String rack) { this.rack = rack; }
    public String getPowerDomain() { return powerDomain; }
    public void setPowerDomain(String powerDomain) { this.powerDomain = powerDomain; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public boolean isAlive() { return alive; }
    public void setAlive(boolean alive) { this.alive = alive; }
    public int getCpuRequestMillicores() { return cpuRequestMillicores; }
    public void setCpuRequestMillicores(int cpuRequestMillicores) { this.cpuRequestMillicores = cpuRequestMillicores; }
    public int getMemoryRequestMb() { return memoryRequestMb; }
    public void setMemoryRequestMb(int memoryRequestMb) { this.memoryRequestMb = memoryRequestMb; }
}
