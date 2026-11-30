package com.cloud.riskplacement.controller;

import com.cloud.riskplacement.model.ClusterNode;
import com.cloud.riskplacement.model.ComparisonReport;
import com.cloud.riskplacement.model.FailureEvent;
import com.cloud.riskplacement.model.ReplicaPod;
import com.cloud.riskplacement.model.WorkloadSpec;
import com.cloud.riskplacement.service.KubernetesClusterService;
import com.cloud.riskplacement.service.PlacementEngineService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class PlacementApiController {

    private final KubernetesClusterService clusterService;
    private final PlacementEngineService placementEngine;

    public PlacementApiController(
            KubernetesClusterService clusterService,
            PlacementEngineService placementEngine) {
        this.clusterService = clusterService;
        this.placementEngine = placementEngine;
    }

    @GetMapping("/cluster/status")
    public Map<String, Object> clusterStatus() {
        List<ClusterNode> nodes = clusterService.getWorkerNodes();
        List<ReplicaPod> pods = clusterService.getLiveWorkloadPods();
        List<FailureEvent> failures = clusterService.getActiveFailures();

        long healthyNodes = nodes.stream().filter(ClusterNode::isHealthy).count();
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("mode", clusterService.getClusterMode());
        resp.put("liveKubernetes", clusterService.isLiveKubernetesConnected());
        resp.put("totalNodes", nodes.size());
        resp.put("healthyNodes", healthyNodes);
        resp.put("nodes", nodes);
        resp.put("pods", pods);
        resp.put("activeFailures", failures);
        return resp;
    }

    @PostMapping("/cluster/reconnect")
    public Map<String, Object> reconnectCluster() {
        boolean connected = clusterService.checkKubernetesConnection();
        return Map.of(
                "liveKubernetes", connected,
                "mode", clusterService.getClusterMode()
        );
    }

    @GetMapping("/workloads")
    public List<ComparisonReport> listWorkloads() {
        return placementEngine.getAllWorkloads();
    }

    @PostMapping("/workloads/deploy")
    public ResponseEntity<ComparisonReport> deployWorkload(@RequestBody WorkloadSpec spec) {
        ComparisonReport report = placementEngine.deployComparison(spec);
        return ResponseEntity.ok(report);
    }

    @PostMapping("/workloads/{appName}/heal")
    public ResponseEntity<ComparisonReport> healWorkload(@PathVariable String appName) {
        return ResponseEntity.ok(placementEngine.healRiskAwareWorkload(appName));
    }

    @DeleteMapping("/workloads/{appName}")
    public ResponseEntity<Map<String, String>> deleteWorkload(@PathVariable String appName) {
        placementEngine.deleteWorkload(appName);
        return ResponseEntity.ok(Map.of("deleted", appName));
    }

    @PostMapping("/chaos/inject")
    public ResponseEntity<FailureEvent> injectFailure(@RequestBody Map<String, String> payload) {
        FailureEvent.Scope scope = FailureEvent.Scope.valueOf(payload.getOrDefault("scope", "RACK").toUpperCase());
        String target = payload.get("target");
        if (target == null || target.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        FailureEvent event = clusterService.injectFailure(scope, target);
        return ResponseEntity.ok(event);
    }

    @PostMapping("/chaos/recover")
    public ResponseEntity<Map<String, String>> recoverFailure(@RequestBody Map<String, String> payload) {
        String scope = payload.getOrDefault("scope", "ALL");
        String target = payload.getOrDefault("target", "");
        clusterService.recoverFailure(scope, target);
        return ResponseEntity.ok(Map.of("status", "recovered", "scope", scope, "target", target));
    }

    @PostMapping("/cluster/reset")
    public ResponseEntity<Map<String, String>> resetAll() {
        clusterService.recoverFailure("ALL", "");
        placementEngine.clearAllWorkloads();
        return ResponseEntity.ok(Map.of("status", "reset_complete"));
    }
}
