package com.cloud.riskplacement.service;

import com.cloud.riskplacement.model.ClusterNode;
import com.cloud.riskplacement.model.ComparisonReport;
import com.cloud.riskplacement.model.PlacementResult;
import com.cloud.riskplacement.model.PlacementStrategy;
import com.cloud.riskplacement.model.ReplicaPod;
import com.cloud.riskplacement.model.WorkloadSpec;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Computes and compares Naive Bin-Packing, Basic Node Anti-Affinity,
 * and Risk-Aware HA Replica Placement strategies.
 */
@Service
public class PlacementEngineService {

    private final RiskModelService riskModelService;
    private final KubernetesClusterService clusterService;
    private final Map<String, ComparisonReport> activeWorkloads = new ConcurrentHashMap<>();

    public PlacementEngineService(
            RiskModelService riskModelService,
            KubernetesClusterService clusterService) {
        this.riskModelService = riskModelService;
        this.clusterService = clusterService;
    }

    public ComparisonReport deployComparison(WorkloadSpec rawSpec) {
        WorkloadSpec spec = sanitizeSpec(rawSpec);
        List<ClusterNode> baseSnapshot = clusterService.getWorkerNodes();

        PlacementResult naive = runNaiveBinPack(spec, cloneNodes(baseSnapshot));
        PlacementResult antiAffinity = runBasicAntiAffinity(spec, cloneNodes(baseSnapshot));
        PlacementResult riskAware = runRiskAwarePlacement(spec, cloneNodes(baseSnapshot));

        boolean k8sApplied = false;
        if (spec.isDeployToKubernetes()) {
            List<ReplicaPod> podsToSchedule = new ArrayList<>();
            podsToSchedule.addAll(naive.getReplicas());
            podsToSchedule.addAll(riskAware.getReplicas());
            k8sApplied = clusterService.deployPodsToKubernetes(spec.getAppName(), podsToSchedule);
        }

        ComparisonReport report = buildReport(spec, naive, antiAffinity, riskAware, k8sApplied);
        activeWorkloads.put(spec.getAppName(), report);
        return refreshReportSurvival(report);
    }

    public ComparisonReport healRiskAwareWorkload(String rawAppName) {
        String appName = sanitizeAppName(rawAppName);
        ComparisonReport existing = activeWorkloads.get(appName);
        if (existing == null) {
            throw new IllegalArgumentException("Workload not found: " + appName);
        }
        WorkloadSpec spec = existing.getSpec();
        List<ClusterNode> baseSnapshot = clusterService.getWorkerNodes();
        PlacementResult healedRiskAware = runRiskAwarePlacement(spec, cloneNodes(baseSnapshot));
        healedRiskAware.getDecisionTrace().add(0, "SELF-HEAL TRIGGERED: Re-optimizing placement on currently healthy nodes.");

        boolean k8sApplied = false;
        if (spec.isDeployToKubernetes()) {
            k8sApplied = clusterService.deployPodsToKubernetes(appName, healedRiskAware.getReplicas());
        }

        ComparisonReport updated = buildReport(
                spec,
                existing.getNaiveResult(),
                existing.getAntiAffinityResult(),
                healedRiskAware,
                k8sApplied || existing.isLiveK8sApplied()
        );
        activeWorkloads.put(appName, updated);
        return refreshReportSurvival(updated);
    }

    public List<ComparisonReport> getAllWorkloads() {
        return activeWorkloads.values().stream()
                .map(this::refreshReportSurvival)
                .sorted(Comparator.comparing(ComparisonReport::getAppName))
                .toList();
    }

    public void deleteWorkload(String appName) {
        String sanitized = sanitizeAppName(appName);
        activeWorkloads.remove(sanitized);
        clusterService.deleteAppWorkloads(sanitized);
    }

    public void clearAllWorkloads() {
        for (String app : new ArrayList<>(activeWorkloads.keySet())) {
            clusterService.deleteAppWorkloads(app);
        }
        activeWorkloads.clear();
    }

    /**
     * Naive Bin-Packing: packs replicas onto the first feasible nodes ordered by zone & rack,
     * co-locating multiple replicas on the same node/rack to minimize fragmentation.
     */
    private PlacementResult runNaiveBinPack(WorkloadSpec spec, List<ClusterNode> nodes) {
        List<ClusterNode> ordered = nodes.stream()
                .sorted(Comparator.comparing(ClusterNode::getZone)
                        .thenComparing(ClusterNode::getRack)
                        .thenComparing(ClusterNode::getAlias))
                .toList();

        List<ClusterNode> selected = new ArrayList<>();
        List<String> trace = new ArrayList<>();

        for (int i = 0; i < spec.getReplicas(); i++) {
            ClusterNode chosen = null;
            for (ClusterNode candidate : ordered) {
                if (candidate.canFit(spec.getCpuRequestMillicores(), spec.getMemoryRequestMb())) {
                    chosen = candidate;
                    break;
                }
            }
            if (chosen == null) {
                trace.add(String.format("Replica #%d could not be scheduled (insufficient healthy capacity).", i + 1));
                break;
            }
            allocate(chosen, spec);
            selected.add(chosen.copy());
            trace.add(String.format("Replica #%d -> %s (%s / %s): first-fit bin-pack (node risk %.1f%%)",
                    i + 1, chosen.getAlias(), chosen.getZone(), chosen.getRack(),
                    chosen.getEffectiveFailureProb() * 100.0));
        }

        return riskModelService.evaluatePlacement(PlacementStrategy.NAIVE_BINPACK, spec, selected, nodes, trace);
    }

    /**
     * Basic Anti-Affinity: enforces 1 replica per node and picks highest available CPU,
     * but ignores Rack/Zone correlation and hardware failure risk.
     */
    private PlacementResult runBasicAntiAffinity(WorkloadSpec spec, List<ClusterNode> nodes) {
        List<ClusterNode> selected = new ArrayList<>();
        List<String> usedNodes = new ArrayList<>();
        List<String> trace = new ArrayList<>();

        for (int i = 0; i < spec.getReplicas(); i++) {
            ClusterNode chosen = nodes.stream()
                    .filter(n -> !usedNodes.contains(n.getName()))
                    .filter(n -> n.canFit(spec.getCpuRequestMillicores(), spec.getMemoryRequestMb()))
                    .max(Comparator.comparingInt(ClusterNode::getAvailableCpuMillicores)
                            .thenComparing(ClusterNode::getZone))
                    .orElse(null);

            if (chosen == null) {
                // Fall back to allowing node reuse if fewer nodes than replicas
                chosen = nodes.stream()
                        .filter(n -> n.canFit(spec.getCpuRequestMillicores(), spec.getMemoryRequestMb()))
                        .max(Comparator.comparingInt(ClusterNode::getAvailableCpuMillicores))
                        .orElse(null);
            }
            if (chosen == null) {
                trace.add(String.format("Replica #%d failed anti-affinity placement.", i + 1));
                break;
            }
            allocate(chosen, spec);
            usedNodes.add(chosen.getName());
            selected.add(chosen.copy());
            trace.add(String.format("Replica #%d -> %s (%s / %s): distinct node with max free CPU (risk %.1f%%)",
                    i + 1, chosen.getAlias(), chosen.getZone(), chosen.getRack(),
                    chosen.getEffectiveFailureProb() * 100.0));
        }

        return riskModelService.evaluatePlacement(PlacementStrategy.BASIC_ANTI_AFFINITY, spec, selected, nodes, trace);
    }

    /**
     * Risk-Aware Placement: greedy marginal-cost construction + 1-swap local search
     * optimizing exact correlated availability, fault-domain spread, latency, and load balance.
     */
    private PlacementResult runRiskAwarePlacement(WorkloadSpec spec, List<ClusterNode> nodes) {
        List<ClusterNode> workingNodes = cloneNodes(nodes);
        List<ClusterNode> chosenRefs = new ArrayList<>();
        List<String> trace = new ArrayList<>();

        // Phase 1: Greedy construction minimizing exact marginal composite cost
        for (int i = 0; i < spec.getReplicas(); i++) {
            ClusterNode bestCandidate = null;
            double bestCost = Double.POSITIVE_INFINITY;

            for (ClusterNode candidate : workingNodes) {
                if (!candidate.canFit(spec.getCpuRequestMillicores(), spec.getMemoryRequestMb())) {
                    continue;
                }
                allocate(candidate, spec);
                List<ClusterNode> trialPlacement = snapshotRefs(chosenRefs, candidate);
                double cost = riskModelService.computeCompositeCost(trialPlacement, workingNodes, spec);
                // Prefer distinct nodes strongly during construction if available
                boolean alreadyUsedNode = chosenRefs.stream().anyMatch(n -> n.getName().equals(candidate.getName()));
                if (alreadyUsedNode) {
                    cost += 0.35;
                }
                deallocate(candidate, spec);

                if (cost < bestCost) {
                    bestCost = cost;
                    bestCandidate = candidate;
                }
            }

            if (bestCandidate == null) {
                trace.add(String.format("Replica #%d could not be placed (no feasible healthy node).", i + 1));
                break;
            }
            allocate(bestCandidate, spec);
            chosenRefs.add(bestCandidate);
            trace.add(String.format(
                    "Replica #%d -> %s (%s / %s, %s tier): node risk %.1f%%, marginal cost %.4f",
                    i + 1, bestCandidate.getAlias(), bestCandidate.getZone(), bestCandidate.getRack(),
                    bestCandidate.getHardwareTier(), bestCandidate.getEffectiveFailureProb() * 100.0, bestCost));
        }

        // Phase 2: 1-swap local search refinement to escape greedy myopia
        if (chosenRefs.size() > 1) {
            double currentCost = riskModelService.computeCompositeCost(
                    chosenRefs.stream().map(ClusterNode::copy).toList(), workingNodes, spec);
            boolean improved = true;
            int passes = 0;
            while (improved && passes < 10) {
                improved = false;
                passes++;
                for (int idx = 0; idx < chosenRefs.size(); idx++) {
                    ClusterNode original = chosenRefs.get(idx);
                    deallocate(original, spec);

                    ClusterNode bestReplacement = original;
                    double bestSwapCost = currentCost;

                    for (ClusterNode candidate : workingNodes) {
                        if (candidate.getName().equals(original.getName())) continue;
                        if (!candidate.canFit(spec.getCpuRequestMillicores(), spec.getMemoryRequestMb())) continue;

                        allocate(candidate, spec);
                        chosenRefs.set(idx, candidate);
                        double trialCost = riskModelService.computeCompositeCost(
                                chosenRefs.stream().map(ClusterNode::copy).toList(), workingNodes, spec);
                        deallocate(candidate, spec);

                        if (trialCost + 1e-7 < bestSwapCost) {
                            bestSwapCost = trialCost;
                            bestReplacement = candidate;
                        }
                    }

                    chosenRefs.set(idx, bestReplacement);
                    allocate(bestReplacement, spec);
                    if (!bestReplacement.getName().equals(original.getName())) {
                        currentCost = bestSwapCost;
                        improved = true;
                        trace.add(String.format(
                                "Local-Swap Refinement: moved replica #%d from %s to %s (%s / %s), new cost %.4f",
                                idx + 1, original.getAlias(), bestReplacement.getAlias(),
                                bestReplacement.getZone(), bestReplacement.getRack(), currentCost));
                    }
                }
            }
        }

        List<ClusterNode> selectedSnapshots = chosenRefs.stream().map(ClusterNode::copy).toList();
        return riskModelService.evaluatePlacement(
                PlacementStrategy.RISK_AWARE, spec, selectedSnapshots, workingNodes, trace);
    }

    private ComparisonReport refreshReportSurvival(ComparisonReport report) {
        Map<String, ClusterNode> currentNodeMap = clusterService.getWorkerNodes().stream()
                .collect(Collectors.toMap(ClusterNode::getName, n -> n, (a, b) -> a));

        Map<String, ReplicaPod> livePodMap = clusterService.getLiveWorkloadPods().stream()
                .collect(Collectors.toMap(ReplicaPod::getPodName, p -> p, (a, b) -> a));

        updateResultSurvival(report.getNaiveResult(), currentNodeMap, livePodMap);
        updateResultSurvival(report.getAntiAffinityResult(), currentNodeMap, livePodMap);
        updateResultSurvival(report.getRiskAwareResult(), currentNodeMap, livePodMap);
        report.setClusterMode(clusterService.getClusterMode());
        return report;
    }

    private void updateResultSurvival(
            PlacementResult result,
            Map<String, ClusterNode> nodeMap,
            Map<String, ReplicaPod> livePodMap) {
        if (result == null) return;
        int surviving = 0;
        for (ReplicaPod pod : result.getReplicas()) {
            ClusterNode currentNode = nodeMap.get(pod.getNodeName());
            boolean nodeHealthy = currentNode != null && currentNode.isHealthy();
            ReplicaPod livePod = livePodMap.get(pod.getPodName());
            if (livePod != null) {
                pod.setAlive(nodeHealthy && livePod.isAlive());
                pod.setStatus(nodeHealthy ? livePod.getStatus() : "Evicted/NodeDown");
            } else {
                pod.setAlive(nodeHealthy);
                pod.setStatus(nodeHealthy ? "Running" : "Evicted/NodeDown");
            }
            if (pod.isAlive()) {
                surviving++;
            }
        }
        result.setSurvivingReplicas(surviving);
        result.setQuorumMet(surviving >= result.getRequiredQuorum());
    }

    private ComparisonReport buildReport(
            WorkloadSpec spec,
            PlacementResult naive,
            PlacementResult antiAffinity,
            PlacementResult riskAware,
            boolean liveK8sApplied) {
        ComparisonReport report = new ComparisonReport();
        report.setAppName(spec.getAppName());
        report.setSpec(spec);
        report.setNaiveResult(naive);
        report.setAntiAffinityResult(antiAffinity);
        report.setRiskAwareResult(riskAware);

        double naiveRisk = naive.getJointFailureProbability();
        double raRisk = riskAware.getJointFailureProbability();
        double reduction = naiveRisk > 1e-9 ? Math.max(0.0, ((naiveRisk - raRisk) / naiveRisk) * 100.0) : 0.0;
        report.setRiskReductionPercent(reduction);
        report.setLiveK8sApplied(liveK8sApplied);
        report.setClusterMode(clusterService.getClusterMode());
        report.setTimestamp(Instant.now().toString());
        return report;
    }

    private void allocate(ClusterNode node, WorkloadSpec spec) {
        node.setCpuUsedMillicores(node.getCpuUsedMillicores() + spec.getCpuRequestMillicores());
        node.setMemoryUsedMb(node.getMemoryUsedMb() + spec.getMemoryRequestMb());
        node.setEffectiveFailureProb(riskModelService.computeEffectiveNodeFailureProb(node));
    }

    private void deallocate(ClusterNode node, WorkloadSpec spec) {
        node.setCpuUsedMillicores(Math.max(0, node.getCpuUsedMillicores() - spec.getCpuRequestMillicores()));
        node.setMemoryUsedMb(Math.max(0, node.getMemoryUsedMb() - spec.getMemoryRequestMb()));
        node.setEffectiveFailureProb(riskModelService.computeEffectiveNodeFailureProb(node));
    }

    private List<ClusterNode> snapshotRefs(List<ClusterNode> existing, ClusterNode extra) {
        List<ClusterNode> list = new ArrayList<>(existing.size() + 1);
        for (ClusterNode n : existing) {
            list.add(n.copy());
        }
        list.add(extra.copy());
        return list;
    }

    private List<ClusterNode> cloneNodes(List<ClusterNode> nodes) {
        return nodes.stream().map(ClusterNode::copy).toList();
    }

    private WorkloadSpec sanitizeSpec(WorkloadSpec raw) {
        WorkloadSpec s = new WorkloadSpec();
        s.setAppName(sanitizeAppName(raw.getAppName()));
        s.setReplicas(Math.max(1, Math.min(12, raw.getReplicas())));
        s.setQuorum(Math.max(1, Math.min(s.getReplicas(), raw.getQuorum())));
        s.setCpuRequestMillicores(Math.max(50, Math.min(1500, raw.getCpuRequestMillicores())));
        s.setMemoryRequestMb(Math.max(64, Math.min(2048, raw.getMemoryRequestMb())));
        s.setSlaTargetAvailability(Math.max(0.9, Math.min(0.999999, raw.getSlaTargetAvailability())));
        s.setRiskWeight(Math.max(0.0, raw.getRiskWeight()));
        s.setLatencyWeight(Math.max(0.0, raw.getLatencyWeight()));
        s.setBalanceWeight(Math.max(0.0, raw.getBalanceWeight()));
        s.setDeployToKubernetes(raw.isDeployToKubernetes());
        return s;
    }

    private String sanitizeAppName(String name) {
        if (name == null || name.isBlank()) {
            return "ha-app";
        }
        String cleaned = name.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9-]", "-")
                .replaceAll("-+", "-")
                .replaceAll("^-|-$", "");
        if (cleaned.isEmpty()) return "ha-app";
        return cleaned.length() > 32 ? cleaned.substring(0, 32) : cleaned;
    }
}
