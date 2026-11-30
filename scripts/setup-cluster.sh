#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CLUSTER_NAME="risk-aware-ha"

if ! kind get clusters | grep -qx "${CLUSTER_NAME}"; then
  echo "[1/3] Creating multi-node kind cluster (${CLUSTER_NAME})..."
  kind create cluster --config "${ROOT_DIR}/k8s/kind-config.yaml" --wait 5m
else
  echo "[1/3] Cluster ${CLUSTER_NAME} already exists."
fi

echo "[2/3] Applying namespaces and RBAC..."
kubectl apply -f "${ROOT_DIR}/k8s/namespace.yaml"
kubectl apply -f "${ROOT_DIR}/k8s/rbac.yaml"

echo "[3/3] Cluster nodes and topology labels:"
kubectl get nodes -L topology.kubernetes.io/zone,topology.cloud/rack,risk.cloud/hardware-tier,risk.cloud/node-risk
