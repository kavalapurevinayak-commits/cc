# RiskGuard HA — Risk-Aware Replica Placement for High-Availability Applications

A Cloud Computing course project implementing a **Risk-Aware Replica Placement Engine** for High-Availability (HA) applications on **Kubernetes** and **Docker**, powered by a **Spring Boot** control plane and an interactive **HTML5/CSS3/JS** topology & chaos dashboard.

---

## 1. Problem Statement & Motivation

Default cloud/Kubernetes schedulers optimize primarily for **resource utilization (bin-packing)** or **simple host-level anti-affinity**. However, cloud failures are frequently **correlated** across shared infrastructure fault domains:
- **Availability Zone (AZ)** outages (fiber cut, regional power/cooling failure)
- **Rack / PDU** outages (Top-of-Rack switch crash, power distribution unit failure)
- **Node** failures (aging hardware, kernel panic, high CPU/memory pressure)

Placing 3 replicas on 3 different nodes inside the *same* Rack or Availability Zone appears redundant at the node level, yet suffers a **single point of correlated failure**.

---

## 2. System Architecture

```
┌─────────────────────────────────────────────────────────────────────────┐
│                    HTML5 / CSS3 / JS Control Dashboard                  │
│   Topology Map (AZ -> Rack -> Node) | Deploy Wizard | Chaos Injection   │
└──────────────────────────────────┬──────────────────────────────────────┘
                                   │ REST API (/api/*)
┌──────────────────────────────────▼──────────────────────────────────────┐
│            Spring Boot Control Plane (placement-controller)             │
│  ┌─────────────────────┐  ┌──────────────────────┐  ┌────────────────┐  │
│  │  RiskModelService   │  │PlacementEngineService│  │KubernetesClient│  │
│  │ Exact Hierarchical  │  │ Naive vs Anti-Aff vs │  │   (Fabric8)    │  │
│  │ Joint Failure Model │  │ Risk-Aware + 1-Swap  │  │ Pods & Taints  │  │
│  └─────────────────────┘  └──────────────────────┘  └───────┬────────┘  │
└─────────────────────────────────────────────────────────────┼───────────┘
                                                              │
┌─────────────────────────────────────────────────────────────▼───────────┐
│              7-Node Kubernetes Cluster (kind: risk-aware-ha)            │
│  az-east-1:   rack-a (worker-e1-ra-1, worker-e1-ra-2) | rack-b (rb-1)   │
│  az-west-2:   rack-c (worker-w2-rc-1, worker-w2-rc-2 [legacy])          │
│  az-central-3:rack-d (worker-c3-rd-1)                                   │
│  Namespace ha-workloads: Live Spring Boot Pods (risk-workload-app)      │
└─────────────────────────────────────────────────────────────────────────┘
```

---

## 3. Mathematical Risk & Placement Model

### Hierarchical Fault Model
Each replica $i$ is placed on a node $n_i$ belonging to Rack $r(n_i)$ and Availability Zone $z(n_i)$. A replica survives iff **all** three fault tiers remain operational:
- Zone failure probability: $p_{zone} = 0.006$
- Rack / PDU failure probability: $p_{rack} = 0.015$
- Effective Node failure probability:
  $$p_{node}(n) = p_{base}(n) \cdot (1 + 0.65 \cdot \max(\text{CPU\_util}(n), \text{Mem\_util}(n)))$$

### Exact Joint Unavailability
Given $k$ replicas and minimum quorum $q$, `RiskModelService` computes the **exact** correlated outage probability via state-space enumeration over $(Z \cup R \cup N)$ (with Monte Carlo fallback for $>16$ distinct domains):
$$P(\text{Outage}) = \sum_{s \in \{0,1\}^{|Z|+|R|+|N|}} P(s) \cdot \mathbb{I}\left[\text{surviving}(s) < q\right]$$

### Multi-Objective Optimization
`PlacementEngineService` uses **Greedy Marginal-Cost Construction + 1-Swap Local Search Refinement** to minimize:
$$\text{Cost}(P) = w_{\text{risk}} \cdot \text{RiskNorm}(P) + w_{\text{lat}} \cdot \text{LatencyNorm}(P) + w_{\text{bal}} \cdot \text{Imbalance}(P)$$

---

## 4. Tech Stack

- **Backend / Control Plane:** Java 21, Spring Boot 3.4.3, Fabric8 Kubernetes Client 6.13.4
- **Sample HA Workload:** Spring Boot microservice (`workload-app`) containerized with Docker
- **Frontend:** Pure HTML5, CSS3, Vanilla JavaScript, inline SVG charts
- **Orchestration & Containers:** Docker, Kubernetes (`kind` 7-node multi-AZ/multi-rack cluster), `kubectl`

---

## 5. Quick Start (Kubernetes + Docker)

### Prerequisites
- Docker
- `kubectl` and `kind`
- Java 21 & Maven 3.8+ (only needed for running local tests outside Docker)

### Option A: Full Live Kubernetes Deployment (`kind`)
```bash
# 1. Create the 7-node multi-AZ/multi-rack Kubernetes cluster & RBAC
./scripts/setup-cluster.sh

# 2. Build Docker images, load them into kind, and deploy the controller
./scripts/build-and-deploy.sh
```
Open the dashboard at **http://localhost:30080**

Verify live Kubernetes pods from CLI:
```bash
kubectl get nodes -L topology.kubernetes.io/zone,topology.cloud/rack,risk.cloud/hardware-tier
kubectl get pods -n ha-workloads -o wide
```

### Option B: Docker Compose (Standalone Simulation Mode)
```bash
docker compose up --build
```
Open **http://localhost:8080**

### Teardown
```bash
./scripts/teardown.sh
```

---

## 6. Course Demo Walkthrough

1. **Inspect Cluster Topology:** Notice `az-east-1` (`rack-a`, `rack-b`), `az-west-2` (`rack-c` with an aging `legacy` node at 8.5% risk), and `az-central-3` (`rack-d`).
2. **Deploy Workload (`payment-api`, k=3, q=1):**
   - **Naive Bin-Pack** packs replicas onto `worker-e1-ra-1` / `rack-a` (`az-east-1`).
   - **Risk-Aware HA** spreads replicas across `az-central-3`, `az-east-1`, and `az-west-2` on low-risk `enterprise` nodes, cutting joint outage risk by **>90%**.
3. **Verify in Kubernetes:** Run `kubectl get pods -n ha-workloads -o wide` to see both `naive` and `risk-aware` Spring Boot pods scheduled onto their respective nodes.
4. **Inject Correlated Rack Failure (`Kill Rack` on `rack-a`):**
   - Kubernetes cordons and taints `rack-a` nodes (`NoExecute`).
   - **Naive** loses all replicas (`0/3` alive, quorum FAILED).
   - **Risk-Aware** retains `2/3` replicas across `az-west-2` and `az-central-3` (quorum HEALTHY).
5. **Self-Heal:** Click **Self-Heal Risk-Aware Pods** to re-optimize and migrate the degraded replica to healthy `rack-b`.
