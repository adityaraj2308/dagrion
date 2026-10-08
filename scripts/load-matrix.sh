#!/usr/bin/env bash
set -euo pipefail
mkdir -p benchmark-results
for workers in 1 5 20; do
  python3 scripts/load-test.py --workers "$workers" --workflows 10000 --tasks 10 --output "benchmark-results/workers-$workers.json"
done
