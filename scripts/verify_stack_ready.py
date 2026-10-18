"""Bounded readiness gate. Unexpected Compose errors fail immediately."""
import argparse
import json
import subprocess
import time
import urllib.error
import urllib.request
import stack_fixtures


def wait_ready(timeout=240, observability=False):
    deadline = time.monotonic() + timeout
    pending = []
    while time.monotonic() < deadline:
        pending = []
        result = subprocess.run(
            ["docker", "compose", "ps", "--format", "json"],
            check=True, capture_output=True, text=True, timeout=20)
        raw = result.stdout.strip()
        services = json.loads(raw) if raw.startswith("[") else [json.loads(line) for line in raw.splitlines()]
        by_name = {service["Service"]: service for service in services}
        for name in ("postgres", "kafka", "backend", "scheduler", "worker", "worker-2", "frontend"):
            service = by_name.get(name, {})
            if service.get("State") != "running" or service.get("Health") not in (None, "", "healthy"):
                pending.append(name)
        urls = [stack_fixtures.BASE + "/actuator/health", "http://127.0.0.1:3000"]
        if observability:
            urls += ["http://127.0.0.1:9090/-/ready", "http://127.0.0.1:3001/api/health",
                     "http://127.0.0.1:3200/ready", "http://127.0.0.1:13133/"]
        for url in urls:
            try:
                with urllib.request.urlopen(url, timeout=3) as response:
                    if response.status != 200:
                        pending.append(url)
            except (OSError, urllib.error.URLError):
                pending.append(url)
        if not pending:
            result = subprocess.run(
                ["docker", "compose", "exec", "-T", "postgres", "psql", "-U", "dagrion", "-d", "dagrion", "-At", "-c",
                 "SELECT count(*) FROM worker WHERE id IN ('worker-01','worker-02') AND status='ONLINE' AND last_heartbeat>clock_timestamp()-interval '15 seconds'"],
                check=True, capture_output=True, text=True, timeout=10)
            if result.stdout.strip() == "2":
                return
            pending.append("Java worker registrations/heartbeats")
        time.sleep(1)
    raise TimeoutError("Stack not ready: " + ", ".join(pending))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--observability", action="store_true")
    wait_ready(observability=parser.parse_args().observability)
    print("PASS Compose and HTTP readiness")
