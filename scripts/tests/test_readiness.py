import json
import subprocess
import unittest
from types import SimpleNamespace
from unittest.mock import patch, MagicMock
import verify_stack_ready as readiness


class ReadinessTests(unittest.TestCase):
    def services(self):
        return "\n".join(json.dumps({"Service": name, "State": "running", "Health": "healthy"})
                         for name in ("postgres", "kafka", "backend", "scheduler", "worker", "worker-2", "frontend"))

    def test_requires_live_worker_heartbeats_after_http_readiness(self):
        response = MagicMock()
        response.__enter__.return_value.status = 200
        with patch.object(readiness.subprocess, "run", side_effect=[SimpleNamespace(stdout=self.services()), SimpleNamespace(stdout="2\n")]) as run, patch.object(readiness.urllib.request, "urlopen", return_value=response):
            readiness.wait_ready()
            self.assertEqual(2, run.call_count)
            self.assertIn("last_heartbeat", run.call_args.args[0][-1])

    def test_compose_error_is_not_swallowed(self):
        with patch.object(readiness.subprocess, "run", side_effect=subprocess.CalledProcessError(1, "docker")):
            with self.assertRaises(subprocess.CalledProcessError):
                readiness.wait_ready()

    def test_unhealthy_service_fails_at_deadline(self):
        response = MagicMock()
        response.__enter__.return_value.status = 200
        with patch.object(readiness.time, "monotonic", side_effect=[0, 0, 2]), patch.object(readiness.time, "sleep"), patch.object(readiness.subprocess, "run", return_value=SimpleNamespace(stdout="[]")), patch.object(readiness.urllib.request, "urlopen", return_value=response):
            with self.assertRaisesRegex(TimeoutError, "postgres"):
                readiness.wait_ready(timeout=1)

    def test_http_failure_never_counts_as_ready(self):
        with patch.object(readiness.time, "monotonic", side_effect=[0, 0, 2]), patch.object(readiness.time, "sleep"), patch.object(readiness.subprocess, "run", return_value=SimpleNamespace(stdout=self.services())), patch.object(readiness.urllib.request, "urlopen", side_effect=OSError("refused")):
            with self.assertRaisesRegex(TimeoutError, "8080"):
                readiness.wait_ready(timeout=1)
