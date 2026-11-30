package com.cloud.workload;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class WorkloadController {

    @Value("${APP_NAME:ha-service}")
    private String appName;

    @Value("${POD_NAME:local-pod}")
    private String podName;

    @Value("${NODE_NAME:local-node}")
    private String nodeName;

    @Value("${PLACEMENT_STRATEGY:unknown}")
    private String placementStrategy;

    private final Instant startedAt = Instant.now();

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("appName", appName);
        body.put("podName", podName);
        body.put("nodeName", nodeName);
        body.put("placementStrategy", placementStrategy);
        body.put("startedAt", startedAt.toString());
        body.put("timestamp", Instant.now().toString());
        return body;
    }

    @GetMapping("/healthz")
    public Map<String, String> healthz() {
        return Map.of("status", "OK");
    }
}
