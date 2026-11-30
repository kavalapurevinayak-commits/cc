#!/usr/bin/env bash
set -euo pipefail

kind delete cluster --name risk-aware-ha
echo "Cluster risk-aware-ha deleted."
