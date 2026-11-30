package com.cloud.riskplacement.service;

import com.cloud.riskplacement.model.ClusterNode;
import com.cloud.riskplacement.model.FailureEvent;
import com.cloud.riskplacement.model.PlacementStrategy;
import com.cloud.riskplacement.model.ReplicaPod;
import io.fabric8.kubernetes.api.model.ContainerBuilder;
import io.fabric8.kubernetes.api.model.EnvVarBuilder;
import io.fabric8.kubernetes.api.model.Node;
import io.fabric8.kubernetes.api.model.NodeBuilder;
import io.fabric8.kubernetes.api.model.NodeCondition;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.ResourceRequirementsBuilder;
import io.fabric8.kubernetes.api.model.Taint;
import io.fabric8.kubernetes.api.model.TaintBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Interfaces with the live Kubernetes cluster (kind/minikube/prod) via Fabric8,
 * or automatically falls back to an accurate in-memory simulated topology if no cluster is reachable.
 */
@Service
public class KubernetesClusterService {

    private static final Logger log = LoggerFactory.getLogger(KubernetesClusterService.class);
    private static final String FAULT_TAINT_KEY = "risk.cloud/fault-injected";

    private final KubernetesClient k8sClient;
    private final RiskModelService riskModelService;

    @Value("${riskplacement.kubernetes.workload-namespace:ha-workloads}")
    private String workloadNamespace;

    @Value("${riskplacement.kubernetes.workload-image:risk-workload-app:1.0.0}")
    private String workloadImage;

    private volatile boolean liveKubernetesConnected = false;
    private final Map<String, ClusterNode> simulatedNodes = new LinkedHashMap<>();
    private final Map<String, FailureEvent> activeFailures = new ConcurrentHashMap<>();
    private final Map<String, List<ReplicaPod>> simulatedPodsByApp = new ConcurrentHashMap<>();

    public KubernetesClusterService(
            @Autowired(required = false) KubernetesClient k8sClient,
            RiskModelService riskModelService) {
        this.k8sClient = k8sClient;
        this.riskModelService = riskModelService;
    }

    @PostConstruct
    public void init() {
        initSimulatedTopology();
        checkKubernetesConnection();
    }

    private void initSimulatedTopology() {
        simulatedNodes.clear();
        addSimNode("risk-aware-ha-worker", "worker-e1-ra-1", "az-east-1", "rack-a", "pdu-1", "enterprise", 0.012, 2000, 4096);
        addSimNode("risk-aware-ha-worker2", "worker-e1-ra-2", "az-east-1", "rack-a", "pdu-1", "standard", 0.035, 2000, 4096);
        addSimNode("risk-aware-ha-worker3", "worker-e1-rb-1", "az-east-1", "rack-b", "pdu-2", "enterprise", 0.015, 2000, 4096);
        addSimNode("risk-aware-ha-worker4", "worker-w2-rc-1", "az-west-2", "rack-c", "pdu-3", "enterprise", 0.014, 2000, 4096);
        addSimNode("risk-aware-ha-worker5", "worker-w2-rc-2", "az-west-2", "rack-c", "pdu-3", "legacy", 0.085, 2000, 4096);
        addSimNode("risk-aware-ha-worker6", "worker-c3-rd-1", "az-central-3", "rack-d", "pdu-4", "enterprise", 0.010, 2000, 4096);
    }

    private void addSimNode(String name, String alias, String zone, String rack, String pdu,
                            String tier, double risk, int cpuM, int memMb) {
        ClusterNode n = new ClusterNode(name, alias, zone, rack, pdu, tier, risk, cpuM, memMb);
        n.setEffectiveFailureProb(riskModelService.computeEffectiveNodeFailureProb(n));
        simulatedNodes.put(name, n);
    }

    public boolean checkKubernetesConnection() {
        if (k8sClient == null) {
            liveKubernetesConnected = false;
            return false;
        }
        try {
            List<Node> nodes = k8sClient.nodes().list().getItems();
            boolean hasWorkers = nodes.stream().anyMatch(n -> !isControlPlane(n));
            liveKubernetesConnected = !nodes.isEmpty() && hasWorkers;
            if (liveKubernetesConnected) {
                log.info("Connected to live Kubernetes cluster with {} total nodes.", nodes.size());
            }
            return liveKubernetesConnected;
        } catch (Exception e) {
            liveKubernetesConnected = false;
            log.warn("Kubernetes cluster not reachable ({}); using SIMULATION mode.", e.getMessage());
            return false;
        }
    }

    public boolean isLiveKubernetesConnected() {
        return liveKubernetesConnected;
    }

    public String getClusterMode() {
        return liveKubernetesConnected ? "LIVE_K8S" : "SIMULATION";
    }

    public List<ClusterNode> getWorkerNodes() {
        if (liveKubernetesConnected) {
            try {
                return fetchLiveWorkerNodes();
            } catch (Exception e) {
                log.warn("Failed fetching live K8s nodes ({}), falling back to simulated view.", e.getMessage());
            }
        }
        return simulatedNodes.values().stream()
                .map(n -> {
                    ClusterNode copy = n.copy();
                    applyFailuresToNode(copy);
                    copy.setEffectiveFailureProb(riskModelService.computeEffectiveNodeFailureProb(copy));
                    return copy;
                })
                .collect(Collectors.toList());
    }

    private List<ClusterNode> fetchLiveWorkerNodes() {
        List<Node> k8sNodes = k8sClient.nodes().list().getItems();
        List<Pod> allPods = k8sClient.pods().inAnyNamespace().list().getItems();

        Map<String, Integer> cpuUsedByNode = new ConcurrentHashMap<>();
        Map<String, Integer> memUsedByNode = new ConcurrentHashMap<>();

        for (Pod pod : allPods) {
            if (pod.getSpec() == null || pod.getSpec().getNodeName() == null) {
                continue;
            }
            String phase = pod.getStatus() != null ? pod.getStatus().getPhase() : "";
            if ("Succeeded".equals(phase) || "Failed".equals(phase)) {
                continue;
            }
            String nodeName = pod.getSpec().getNodeName();
            if (pod.getSpec().getContainers() != null) {
                for (var c : pod.getSpec().getContainers()) {
                    if (c.getResources() != null && c.getResources().getRequests() != null) {
                        Quantity cpuQ = c.getResources().getRequests().get("cpu");
                        Quantity memQ = c.getResources().getRequests().get("memory");
                        if (cpuQ != null) {
                            cpuUsedByNode.merge(nodeName, parseCpuMillicores(cpuQ), Integer::sum);
                        }
                        if (memQ != null) {
                            memUsedByNode.merge(nodeName, parseMemoryMb(memQ), Integer::sum);
                        }
                    }
                }
            }
        }

        List<ClusterNode> result = new ArrayList<>();
        for (Node n : k8sNodes) {
            if (isControlPlane(n)) {
                continue;
            }
            Map<String, String> labels = n.getMetadata() != null && n.getMetadata().getLabels() != null
                    ? n.getMetadata().getLabels()
                    : Map.of();
            String name = n.getMetadata().getName();
            String alias = labels.getOrDefault("node-alias", name);
            String zone = labels.getOrDefault("topology.kubernetes.io/zone", "default-zone");
            String rack = labels.getOrDefault("topology.cloud/rack", "default-rack");
            String pdu = labels.getOrDefault("topology.cloud/power-domain", "pdu-1");
            String tier = labels.getOrDefault("risk.cloud/hardware-tier", "standard");
            double baseRisk = parseDouble(labels.get("risk.cloud/node-risk"), 0.020);

            int cpuCap = 2000;
            int memCap = 4096;
            if (n.getStatus() != null && n.getStatus().getAllocatable() != null) {
                Quantity cpuQ = n.getStatus().getAllocatable().get("cpu");
                Quantity memQ = n.getStatus().getAllocatable().get("memory");
                if (cpuQ != null) {
                    cpuCap = Math.min(8000, Math.max(500, parseCpuMillicores(cpuQ)));
                }
                if (memQ != null) {
                    memCap = Math.min(16384, Math.max(512, parseMemoryMb(memQ)));
                }
            }

            boolean k8sReady = isNodeReady(n);
            boolean unschedulable = n.getSpec() != null && Boolean.TRUE.equals(n.getSpec().getUnschedulable());
            boolean hasFaultTaint = n.getSpec() != null && n.getSpec().getTaints() != null
                    && n.getSpec().getTaints().stream().anyMatch(t -> FAULT_TAINT_KEY.equals(t.getKey()));

            ClusterNode cn = new ClusterNode(name, alias, zone, rack, pdu, tier, baseRisk, cpuCap, memCap);
            cn.setCpuUsedMillicores(cpuUsedByNode.getOrDefault(name, 0));
            cn.setMemoryUsedMb(memUsedByNode.getOrDefault(name, 0));
            cn.setHealthy(k8sReady && !hasFaultTaint);
            cn.setCordoned(unschedulable);
            cn.setFaultInjected(hasFaultTaint);
            applyFailuresToNode(cn);
            cn.setEffectiveFailureProb(riskModelService.computeEffectiveNodeFailureProb(cn));
            result.add(cn);
        }

        result.sort(Comparator.comparing(ClusterNode::getZone)
                .thenComparing(ClusterNode::getRack)
                .thenComparing(ClusterNode::getAlias));
        return result;
    }

    private void applyFailuresToNode(ClusterNode node) {
        for (FailureEvent event : activeFailures.values()) {
            if (!event.isActive()) continue;
            boolean match = switch (event.getScope()) {
                case NODE -> node.getName().equals(event.getTarget()) || node.getAlias().equals(event.getTarget());
                case RACK -> node.getRack().equals(event.getTarget());
                case ZONE -> node.getZone().equals(event.getTarget());
            };
            if (match) {
                node.setHealthy(false);
                node.setFaultInjected(true);
                node.setFaultReason(event.getScope() + ":" + event.getTarget());
            }
        }
    }

    public boolean deployPodsToKubernetes(String appName, List<ReplicaPod> podsToDeploy) {
        if (!liveKubernetesConnected) {
            simulatedPodsByApp.compute(appName, (k, existing) -> {
                List<ReplicaPod> list = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
                // Replace pods for the strategies present in podsToDeploy
                var incomingStrategies = podsToDeploy.stream().map(ReplicaPod::getStrategy).collect(Collectors.toSet());
                list.removeIf(p -> incomingStrategies.contains(p.getStrategy()));
                list.addAll(podsToDeploy);
                return list;
            });
            updateSimulatedResourceUsage();
            return false;
        }

        try {
            ensureWorkloadNamespace();
            var incomingStrategies = podsToDeploy.stream()
                    .map(p -> p.getStrategy().getLabelValue())
                    .collect(Collectors.toSet());

            for (String strategyLabel : incomingStrategies) {
                k8sClient.pods().inNamespace(workloadNamespace)
                        .withLabels(Map.of("app", appName, "placement-strategy", strategyLabel))
                        .delete();
            }

            // Brief wait for old pods with same names to clear if re-deploying same app
            waitForPodDeletion(appName, incomingStrategies);

            for (ReplicaPod rp : podsToDeploy) {
                Pod pod = new PodBuilder()
                        .withNewMetadata()
                        .withName(rp.getPodName())
                        .withNamespace(workloadNamespace)
                        .withLabels(Map.of(
                                "app", appName,
                                "app.kubernetes.io/part-of", "risk-aware-placement",
                                "placement-strategy", rp.getStrategy().getLabelValue()
                        ))
                        .endMetadata()
                        .withNewSpec()
                        .withNodeName(rp.getNodeName())
                        .withTerminationGracePeriodSeconds(1L)
                        .addToContainers(new ContainerBuilder()
                                .withName("workload")
                                .withImage(workloadImage)
                                .withImagePullPolicy("IfNotPresent")
                                .addNewPort().withContainerPort(8081).endPort()
                                .withEnv(
                                        new EnvVarBuilder().withName("APP_NAME").withValue(appName).build(),
                                        new EnvVarBuilder().withName("POD_NAME").withValue(rp.getPodName()).build(),
                                        new EnvVarBuilder().withName("NODE_NAME").withValue(rp.getNodeAlias()).build(),
                                        new EnvVarBuilder().withName("PLACEMENT_STRATEGY").withValue(rp.getStrategy().getLabelValue()).build()
                                )
                                .withResources(new ResourceRequirementsBuilder()
                                        .addToRequests("cpu", new Quantity(rp.getCpuRequestMillicores() + "m"))
                                        .addToRequests("memory", new Quantity(rp.getMemoryRequestMb() + "Mi"))
                                        .addToLimits("cpu", new Quantity(Math.max(250, rp.getCpuRequestMillicores() * 2) + "m"))
                                        .addToLimits("memory", new Quantity(Math.max(256, rp.getMemoryRequestMb() * 2) + "Mi"))
                                        .build())
                                .build())
                        .endSpec()
                        .build();

                k8sClient.pods().inNamespace(workloadNamespace).resource(pod).create();
            }
            return true;
        } catch (Exception e) {
            log.error("Failed deploying pods to Kubernetes for app {}: {}", appName, e.getMessage(), e);
            return false;
        }
    }

    public void deleteAppWorkloads(String appName) {
        simulatedPodsByApp.remove(appName);
        updateSimulatedResourceUsage();
        if (liveKubernetesConnected) {
            try {
                k8sClient.pods().inNamespace(workloadNamespace)
                        .withLabel("app", appName)
                        .delete();
            } catch (Exception e) {
                log.warn("Error deleting K8s pods for {}: {}", appName, e.getMessage());
            }
        }
    }

    public List<ReplicaPod> getLiveWorkloadPods() {
        if (!liveKubernetesConnected) {
            List<ReplicaPod> all = new ArrayList<>();
            Map<String, ClusterNode> nodeMap = getWorkerNodes().stream()
                    .collect(Collectors.toMap(ClusterNode::getName, n -> n, (a, b) -> a));
            for (List<ReplicaPod> list : simulatedPodsByApp.values()) {
                for (ReplicaPod p : list) {
                    ClusterNode node = nodeMap.get(p.getNodeName());
                    boolean alive = node != null && node.isHealthy();
                    p.setAlive(alive);
                    p.setStatus(alive ? "Running" : "Evicted/NodeDown");
                    all.add(p);
                }
            }
            return all;
        }

        try {
            List<Pod> k8sPods = k8sClient.pods().inNamespace(workloadNamespace).list().getItems();
            Map<String, ClusterNode> nodeMap = getWorkerNodes().stream()
                    .collect(Collectors.toMap(ClusterNode::getName, n -> n, (a, b) -> a));
            List<ReplicaPod> pods = new ArrayList<>();

            for (Pod kp : k8sPods) {
                Map<String, String> labels = kp.getMetadata().getLabels() != null
                        ? kp.getMetadata().getLabels() : Map.of();
                String app = labels.getOrDefault("app", "unknown");
                String stratStr = labels.getOrDefault("placement-strategy", "risk-aware");
                PlacementStrategy strategy = parseStrategy(stratStr);
                String nodeName = kp.getSpec() != null ? kp.getSpec().getNodeName() : "";
                ClusterNode cn = nodeMap.get(nodeName);
                String phase = kp.getStatus() != null ? kp.getStatus().getPhase() : "Unknown";
                boolean terminating = kp.getMetadata().getDeletionTimestamp() != null;
                boolean nodeHealthy = cn != null && cn.isHealthy();
                boolean alive = !terminating && nodeHealthy && ("Running".equals(phase) || "Pending".equals(phase));

                ReplicaPod rp = new ReplicaPod();
                rp.setPodName(kp.getMetadata().getName());
                rp.setAppName(app);
                rp.setStrategy(strategy);
                rp.setNodeName(nodeName);
                rp.setNodeAlias(cn != null ? cn.getAlias() : nodeName);
                rp.setZone(cn != null ? cn.getZone() : "unknown");
                rp.setRack(cn != null ? cn.getRack() : "unknown");
                rp.setPowerDomain(cn != null ? cn.getPowerDomain() : "unknown");
                rp.setStatus(terminating ? "Terminating" : phase);
                rp.setAlive(alive);
                pods.add(rp);
            }
            pods.sort(Comparator.comparing(ReplicaPod::getAppName).thenComparing(ReplicaPod::getPodName));
            return pods;
        } catch (Exception e) {
            log.warn("Error reading K8s pods: {}", e.getMessage());
            return List.of();
        }
    }

    public FailureEvent injectFailure(FailureEvent.Scope scope, String target) {
        String id = scope.name().toLowerCase() + "-" + target;
        FailureEvent event = activeFailures.computeIfAbsent(id, k -> new FailureEvent(UUID.randomUUID().toString(), scope, target));
        event.setActive(true);

        if (liveKubernetesConnected) {
            for (ClusterNode node : getWorkerNodes()) {
                boolean match = switch (scope) {
                    case NODE -> node.getName().equals(target) || node.getAlias().equals(target);
                    case RACK -> node.getRack().equals(target);
                    case ZONE -> node.getZone().equals(target);
                };
                if (match) {
                    taintAndCordonNode(node.getName(), true);
                }
            }
        }
        return event;
    }

    public void recoverFailure(String scopeOrAll, String target) {
        if ("ALL".equalsIgnoreCase(scopeOrAll)) {
            activeFailures.clear();
            if (liveKubernetesConnected) {
                for (ClusterNode node : getWorkerNodes()) {
                    taintAndCordonNode(node.getName(), false);
                }
            }
            return;
        }

        FailureEvent.Scope scope = FailureEvent.Scope.valueOf(scopeOrAll.toUpperCase());
        String key = scope.name().toLowerCase() + "-" + target;
        activeFailures.remove(key);

        if (liveKubernetesConnected) {
            for (ClusterNode node : getWorkerNodes()) {
                boolean stillAffected = false;
                for (FailureEvent fe : activeFailures.values()) {
                    if (!fe.isActive()) continue;
                    boolean m = switch (fe.getScope()) {
                        case NODE -> node.getName().equals(fe.getTarget()) || node.getAlias().equals(fe.getTarget());
                        case RACK -> node.getRack().equals(fe.getTarget());
                        case ZONE -> node.getZone().equals(fe.getTarget());
                    };
                    if (m) {
                        stillAffected = true;
                        break;
                    }
                }
                if (!stillAffected) {
                    taintAndCordonNode(node.getName(), false);
                }
            }
        }
    }

    public List<FailureEvent> getActiveFailures() {
        return new ArrayList<>(activeFailures.values());
    }

    private void taintAndCordonNode(String nodeName, boolean injectFault) {
        try {
            k8sClient.nodes().withName(nodeName).edit(n -> {
                NodeBuilder nb = new NodeBuilder(n);
                List<Taint> existingTaints = n.getSpec() != null && n.getSpec().getTaints() != null
                        ? new ArrayList<>(n.getSpec().getTaints())
                        : new ArrayList<>();
                existingTaints.removeIf(t -> FAULT_TAINT_KEY.equals(t.getKey()));
                if (injectFault) {
                    existingTaints.add(new TaintBuilder()
                            .withKey(FAULT_TAINT_KEY)
                            .withValue("true")
                            .withEffect("NoExecute")
                            .build());
                }
                return nb.editSpec()
                        .withUnschedulable(injectFault)
                        .withTaints(existingTaints)
                        .endSpec()
                        .build();
            });
        } catch (Exception e) {
            log.warn("Could not update taint/cordon on node {}: {}", nodeName, e.getMessage());
        }
    }

    private void ensureWorkloadNamespace() {
        if (k8sClient.namespaces().withName(workloadNamespace).get() == null) {
            k8sClient.namespaces().resource(
                    new io.fabric8.kubernetes.api.model.NamespaceBuilder()
                            .withNewMetadata().withName(workloadNamespace).endMetadata()
                            .build()
            ).create();
        }
    }

    private void waitForPodDeletion(String appName, java.util.Set<String> strategies) {
        long deadline = System.currentTimeMillis() + 6000;
        while (System.currentTimeMillis() < deadline) {
            List<Pod> remaining = k8sClient.pods().inNamespace(workloadNamespace)
                    .withLabel("app", appName)
                    .list()
                    .getItems()
                    .stream()
                    .filter(p -> {
                        String s = p.getMetadata().getLabels() != null
                                ? p.getMetadata().getLabels().get("placement-strategy") : "";
                        return strategies.contains(s);
                    })
                    .toList();
            if (remaining.isEmpty()) {
                return;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void updateSimulatedResourceUsage() {
        for (ClusterNode node : simulatedNodes.values()) {
            node.setCpuUsedMillicores(0);
            node.setMemoryUsedMb(0);
        }
        for (List<ReplicaPod> pods : simulatedPodsByApp.values()) {
            for (ReplicaPod p : pods) {
                ClusterNode n = simulatedNodes.get(p.getNodeName());
                if (n != null && n.isHealthy()) {
                    n.setCpuUsedMillicores(n.getCpuUsedMillicores() + p.getCpuRequestMillicores());
                    n.setMemoryUsedMb(n.getMemoryUsedMb() + p.getMemoryRequestMb());
                }
            }
        }
    }

    private boolean isControlPlane(Node n) {
        if (n.getMetadata() == null || n.getMetadata().getLabels() == null) return false;
        Map<String, String> l = n.getMetadata().getLabels();
        return l.containsKey("node-role.kubernetes.io/control-plane")
                || l.containsKey("node-role.kubernetes.io/master");
    }

    private boolean isNodeReady(Node n) {
        if (n.getStatus() == null || n.getStatus().getConditions() == null) return false;
        for (NodeCondition c : n.getStatus().getConditions()) {
            if ("Ready".equals(c.getType())) {
                return "True".equalsIgnoreCase(c.getStatus());
            }
        }
        return false;
    }

    private int parseCpuMillicores(Quantity q) {
        String s = q.getAmount();
        String format = q.getFormat();
        try {
            double val = Double.parseDouble(s);
            if ("m".equals(format)) return (int) Math.round(val);
            if ("n".equals(format)) return (int) Math.round(val / 1_000_000.0);
            return (int) Math.round(val * 1000.0);
        } catch (Exception e) {
            return 0;
        }
    }

    private int parseMemoryMb(Quantity q) {
        try {
            long bytes = Quantity.getAmountInBytes(q).longValue();
            return (int) (bytes / (1024 * 1024));
        } catch (Exception e) {
            return 0;
        }
    }

    private double parseDouble(String v, double fallback) {
        if (v == null) return fallback;
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private PlacementStrategy parseStrategy(String val) {
        for (PlacementStrategy s : PlacementStrategy.values()) {
            if (s.getLabelValue().equalsIgnoreCase(val)) {
                return s;
            }
        }
        return PlacementStrategy.RISK_AWARE;
    }
}
