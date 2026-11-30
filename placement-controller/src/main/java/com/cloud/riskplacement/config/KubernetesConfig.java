package com.cloud.riskplacement.config;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class KubernetesConfig {

    private static final Logger log = LoggerFactory.getLogger(KubernetesConfig.class);

    @Value("${riskplacement.kubernetes.enabled:true}")
    private boolean k8sEnabled;

    @Bean(destroyMethod = "close")
    public KubernetesClient kubernetesClient() {
        if (!k8sEnabled) {
            log.info("Kubernetes integration disabled by configuration; running in SIMULATION mode.");
            return null;
        }
        try {
            KubernetesClient client = new KubernetesClientBuilder().build();
            log.info("Initialized Fabric8 KubernetesClient (masterUrl={})", client.getMasterUrl());
            return client;
        } catch (Exception e) {
            log.warn("Could not initialize KubernetesClient ({}). Falling back to SIMULATION mode.", e.getMessage());
            return null;
        }
    }
}
