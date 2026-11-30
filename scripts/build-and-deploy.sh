#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CLUSTER_NAME="risk-aware-ha"

echo "[1/4] Building Docker image for workload-app..."
docker build -t risk-workload-app:1.0.0 "${ROOT_DIR}/workload-app"

echo "[2/4] Building Docker image for placement-controller..."
docker build -t risk-placement-controller:1.0.0 "${ROOT_DIR}/placement-controller"

echo "[3/4] Loading Docker images into kind cluster (${CLUSTER_NAME})..."
kind load docker-image risk-workload-app:1.0.0 --name "${CLUSTER_NAME}"
kind load docker-image risk-placement-controller:1.0.0 --name "${CLUSTER_NAME}"

echo "[4/4] Deploying placement-controller to Kubernetes..."
kubectl apply -f "${ROOT_DIR}/k8s/namespace.yaml"
kubectl apply -f "${ROOT_DIR}/k8s/rbac.yaml"
kubectl apply -f "${ROOT_DIR}/k8s/placement-controller.yaml"
kubectl rollout status deployment/risk-placement-controller -n risk-control-plane --timeout=120s

echo ""
echo "Deployment complete! Open the dashboard at: http://localhost:30080"
