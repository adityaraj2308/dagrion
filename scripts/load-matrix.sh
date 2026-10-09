#!/usr/bin/env bash
set -euo pipefail
mkdir -p benchmark-results
# Explicitly select WORKFLOWS=10000 TIMEOUT=14400 for the final-large run.
for workers in 1 5 20; do
  python3 scripts/load-test.py --workers "$workers" --workflows "${WORKFLOWS:-1000}" --tasks 10 \
    --timeout "${TIMEOUT:-3600}" --stall-timeout 300 --progress-interval 10 \
    --output "benchmark-results/workers-$workers.json"
done
