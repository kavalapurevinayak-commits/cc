package com.cloud.riskplacement.service;

import com.cloud.riskplacement.model.ClusterNode;
import com.cloud.riskplacement.model.PlacementResult;
import com.cloud.riskplacement.model.PlacementStrategy;
import com.cloud.riskplacement.model.ReplicaPod;
import com.cloud.riskplacement.model.WorkloadSpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Evaluates hierarchical correlated failure risk across Availability Zones, Racks, and Nodes.
 */
@Service
public class RiskModelService {

    @Value("${riskplacement.risk.zone-failure-prob:0.006}")
    private double zoneFailureProb = 0.006;

    @Value("${riskplacement.risk.rack-failure-prob:0.015}")
    private double rackFailureProb = 0.015;

    public double computeEffectiveNodeFailureProb(ClusterNode node) {
        if (!node.isHealthy()) {
            return 1.0;
        }
        double loadPressure = Math.max(node.getCpuUtilization(), node.getMemoryUtilization());
        double effective = node.getBaseNodeFailureProb() * (1.0 + 0.65 * loadPressure);
        return Math.min(0.95, Math.max(0.001, effective));
    }

    /**
     * Computes exact joint unavailability P(survivingReplicas < quorum) across correlated
     * Zone -> Rack -> Node fault domains, falling back to Monte Carlo if domain count > 16.
     */
    public double computeJointFailureProbability(List<ClusterNode> placedNodes, int requiredQuorum) {
        if (placedNodes.isEmpty()) {
            return 1.0;
        }
        int quorum = Math.max(1, Math.min(requiredQuorum, placedNodes.size()));

        List<String> zones = new ArrayList<>();
        Map<String, Integer> zoneIndex = new HashMap<>();
        List<String> racks = new ArrayList<>();
        Map<String, Integer> rackIndex = new HashMap<>();
        List<ClusterNode> uniqueNodes = new ArrayList<>();
        Map<String, Integer> nodeIndex = new HashMap<>();

        for (ClusterNode n : placedNodes) {
            zoneIndex.computeIfAbsent(n.getZone(), z -> {
                zones.add(z);
                return zones.size() - 1;
            });
            String rackKey = n.getZone() + "/" + n.getRack();
            rackIndex.computeIfAbsent(rackKey, r -> {
                racks.add(r);
                return racks.size() - 1;
            });
            nodeIndex.computeIfAbsent(n.getName(), name -> {
                uniqueNodes.add(n);
                return uniqueNodes.size() - 1;
            });
        }

        int numZones = zones.size();
        int numRacks = racks.size();
        int numNodes = uniqueNodes.size();
        int totalDomains = numZones + numRacks + numNodes;

        int[] replicaZ = new int[placedNodes.size()];
        int[] replicaR = new int[placedNodes.size()];
        int[] replicaN = new int[placedNodes.size()];
        for (int i = 0; i < placedNodes.size(); i++) {
            ClusterNode n = placedNodes.get(i);
            replicaZ[i] = zoneIndex.get(n.getZone());
            replicaR[i] = rackIndex.get(n.getZone() + "/" + n.getRack());
            replicaN[i] = nodeIndex.get(n.getName());
        }

        double[] nodeFailProbs = new double[numNodes];
        for (int i = 0; i < numNodes; i++) {
            nodeFailProbs[i] = computeEffectiveNodeFailureProb(uniqueNodes.get(i));
        }

        if (totalDomains <= 16) {
            return exactStateEnumeration(
                    numZones, numRacks, numNodes,
                    replicaZ, replicaR, replicaN,
                    nodeFailProbs, quorum);
        }
        return monteCarloSimulation(
                numZones, numRacks, numNodes,
                replicaZ, replicaR, replicaN,
                nodeFailProbs, quorum);
    }

    private double exactStateEnumeration(
            int numZones, int numRacks, int numNodes,
            int[] replicaZ, int[] replicaR, int[] replicaN,
            double[] nodeFailProbs, int quorum) {

        int totalBits = numZones + numRacks + numNodes;
        int totalStates = 1 << totalBits;
        double outageProb = 0.0;

        for (int mask = 0; mask < totalStates; mask++) {
            double stateProb = 1.0;

            for (int z = 0; z < numZones; z++) {
                boolean failed = (mask & (1 << z)) != 0;
                stateProb *= failed ? zoneFailureProb : (1.0 - zoneFailureProb);
            }
            for (int r = 0; r < numRacks; r++) {
                boolean failed = (mask & (1 << (numZones + r))) != 0;
                stateProb *= failed ? rackFailureProb : (1.0 - rackFailureProb);
            }
            for (int n = 0; n < numNodes; n++) {
                boolean failed = (mask & (1 << (numZones + numRacks + n))) != 0;
                double pFail = nodeFailProbs[n];
                stateProb *= failed ? pFail : (1.0 - pFail);
            }

            if (stateProb == 0.0) {
                continue;
            }

            int aliveCount = 0;
            for (int i = 0; i < replicaZ.length; i++) {
                boolean zFailed = (mask & (1 << replicaZ[i])) != 0;
                boolean rFailed = (mask & (1 << (numZones + replicaR[i]))) != 0;
                boolean nFailed = (mask & (1 << (numZones + numRacks + replicaN[i]))) != 0;
                if (!zFailed && !rFailed && !nFailed) {
                    aliveCount++;
                }
            }

            if (aliveCount < quorum) {
                outageProb += stateProb;
            }
        }
        return Math.min(1.0, Math.max(0.0, outageProb));
    }

    private double monteCarloSimulation(
            int numZones, int numRacks, int numNodes,
            int[] replicaZ, int[] replicaR, int[] replicaN,
            double[] nodeFailProbs, int quorum) {
        Random rng = new Random(42L);
        int samples = 25_000;
        int outages = 0;

        for (int s = 0; s < samples; s++) {
            boolean[] zFail = new boolean[numZones];
            boolean[] rFail = new boolean[numRacks];
            boolean[] nFail = new boolean[numNodes];
            for (int i = 0; i < numZones; i++) zFail[i] = rng.nextDouble() < zoneFailureProb;
            for (int i = 0; i < numRacks; i++) rFail[i] = rng.nextDouble() < rackFailureProb;
            for (int i = 0; i < numNodes; i++) nFail[i] = rng.nextDouble() < nodeFailProbs[i];

            int alive = 0;
            for (int i = 0; i < replicaZ.length; i++) {
                if (!zFail[replicaZ[i]] && !rFail[replicaR[i]] && !nFail[replicaN[i]]) {
                    alive++;
                }
            }
            if (alive < quorum) {
                outages++;
            }
        }
        return (double) outages / samples;
    }

    public double computeCorrelatedOverlapScore(List<ClusterNode> placedNodes) {
        int k = placedNodes.size();
        if (k <= 1) {
            return 0.0;
        }
        double totalPairPenalty = 0.0;
        int pairs = 0;
        for (int i = 0; i < k; i++) {
            for (int j = i + 1; j < k; j++) {
                pairs++;
                ClusterNode a = placedNodes.get(i);
                ClusterNode b = placedNodes.get(j);
                if (a.getName().equals(b.getName())) {
                    totalPairPenalty += 1.0;
                } else if (a.getZone().equals(b.getZone()) && a.getRack().equals(b.getRack())) {
                    totalPairPenalty += 0.65;
                } else if (a.getZone().equals(b.getZone())) {
                    totalPairPenalty += 0.25;
                }
            }
        }
        return pairs == 0 ? 0.0 : totalPairPenalty / pairs;
    }

    public double computeEstimatedLatencyMs(List<ClusterNode> placedNodes) {
        int k = placedNodes.size();
        if (k <= 1) {
            return 1.0;
        }
        double totalMs = 0.0;
        int pairs = 0;
        for (int i = 0; i < k; i++) {
            for (int j = i + 1; j < k; j++) {
                pairs++;
                ClusterNode a = placedNodes.get(i);
                ClusterNode b = placedNodes.get(j);
                if (a.getName().equals(b.getName())) {
                    totalMs += 0.4;
                } else if (a.getZone().equals(b.getZone()) && a.getRack().equals(b.getRack())) {
                    totalMs += 1.2;
                } else if (a.getZone().equals(b.getZone())) {
                    totalMs += 2.8;
                } else {
                    totalMs += 11.5;
                }
            }
        }
        return pairs == 0 ? 1.0 : totalMs / pairs;
    }

    public double computeResourceBalanceScore(List<ClusterNode> clusterSnapshot) {
        if (clusterSnapshot.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        int activeCount = 0;
        for (ClusterNode n : clusterSnapshot) {
            if (n.isHealthy()) {
                sum += n.getCpuUtilization();
                activeCount++;
            }
        }
        if (activeCount == 0) {
            return 0.0;
        }
        double mean = sum / activeCount;
        double var = 0.0;
        for (ClusterNode n : clusterSnapshot) {
            if (n.isHealthy()) {
                double diff = n.getCpuUtilization() - mean;
                var += diff * diff;
            }
        }
        double stdDev = Math.sqrt(var / activeCount);
        return Math.max(0.0, 1.0 - stdDev * 2.5);
    }

    public double computeCompositeCost(
            List<ClusterNode> placedNodes,
            List<ClusterNode> clusterAfterPlacement,
            WorkloadSpec spec) {
        double jointFail = computeJointFailureProbability(placedNodes, spec.getQuorum());
        double overlap = computeCorrelatedOverlapScore(placedNodes);
        double latencyNorm = Math.min(1.0, computeEstimatedLatencyMs(placedNodes) / 15.0);
        double imbalance = 1.0 - computeResourceBalanceScore(clusterAfterPlacement);

        // Amplify outage risk so tiny availability differences (99.9% vs 99.999%) dominate when riskWeight is high
        double normalizedRisk = Math.min(1.0, Math.log10(1.0 + jointFail * 10000.0) / 4.0) * 0.7 + overlap * 0.3;

        double totalW = Math.max(0.001, spec.getRiskWeight() + spec.getLatencyWeight() + spec.getBalanceWeight());
        return (spec.getRiskWeight() * normalizedRisk
                + spec.getLatencyWeight() * latencyNorm
                + spec.getBalanceWeight() * imbalance) / totalW;
    }

    public PlacementResult evaluatePlacement(
            PlacementStrategy strategy,
            WorkloadSpec spec,
            List<ClusterNode> selectedNodes,
            List<ClusterNode> clusterAfterPlacement,
            List<String> decisionTrace) {

        PlacementResult result = new PlacementResult();
        result.setStrategy(strategy);
        result.setAppName(spec.getAppName());
        result.setRequestedReplicas(spec.getReplicas());
        result.setPlacedReplicas(selectedNodes.size());
        result.setRequiredQuorum(Math.min(spec.getQuorum(), spec.getReplicas()));
        result.setDecisionTrace(decisionTrace);

        Set<String> zones = new HashSet<>();
        Set<String> racks = new HashSet<>();
        Set<String> nodes = new HashSet<>();
        List<ReplicaPod> pods = new ArrayList<>();

        int surviving = 0;
        for (int i = 0; i < selectedNodes.size(); i++) {
            ClusterNode n = selectedNodes.get(i);
            zones.add(n.getZone());
            racks.add(n.getZone() + "/" + n.getRack());
            nodes.add(n.getName());

            ReplicaPod pod = new ReplicaPod();
            pod.setPodName(spec.getAppName() + "-" + strategy.getLabelValue() + "-" + (i + 1));
            pod.setAppName(spec.getAppName());
            pod.setStrategy(strategy);
            pod.setNodeName(n.getName());
            pod.setNodeAlias(n.getAlias());
            pod.setZone(n.getZone());
            pod.setRack(n.getRack());
            pod.setPowerDomain(n.getPowerDomain());
            pod.setCpuRequestMillicores(spec.getCpuRequestMillicores());
            pod.setMemoryRequestMb(spec.getMemoryRequestMb());
            pod.setAlive(n.isHealthy());
            pod.setStatus(n.isHealthy() ? "Running" : "Evicted/NodeDown");
            if (n.isHealthy()) {
                surviving++;
            }
            pods.add(pod);
        }

        double jointFail = selectedNodes.size() < spec.getQuorum()
                ? 1.0
                : computeJointFailureProbability(selectedNodes, spec.getQuorum());
        double availability = Math.max(0.0, 1.0 - jointFail);

        result.setReplicas(pods);
        result.setSurvivingReplicas(surviving);
        result.setQuorumMet(surviving >= result.getRequiredQuorum());
        result.setDistinctZones(zones.size());
        result.setDistinctRacks(racks.size());
        result.setDistinctNodes(nodes.size());
        result.setJointFailureProbability(jointFail);
        result.setAvailability(availability);
        result.setCorrelatedOverlapScore(computeCorrelatedOverlapScore(selectedNodes));
        result.setEstimatedLatencyMs(computeEstimatedLatencyMs(selectedNodes));
        result.setResourceBalanceScore(computeResourceBalanceScore(clusterAfterPlacement));
        result.setCompositeCost(computeCompositeCost(selectedNodes, clusterAfterPlacement, spec));
        result.setMeetsSla(selectedNodes.size() == spec.getReplicas() && availability >= spec.getSlaTargetAvailability());

        return result;
    }
}
