import argparse
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('load_test', Path(__file__).parents[1] / 'load-test.py')
load = importlib.util.module_from_spec(spec)
spec.loader.exec_module(load)


class BenchmarkTests(unittest.TestCase):
    def test_stall_ignores_retries_and_regressing_counts(self):
        watch = load.ProgressWatch(0, 10)
        watch.check(4, 1, 0, 0)
        watch.check(10, 0, 0, 0)
        with self.assertRaisesRegex(RuntimeError, 'Stalled'):
            watch.check(14, 1, 0, 0)

    def test_durable_completion_resets_stall(self):
        watch = load.ProgressWatch(0, 10)
        watch.check(9, 0, 0, 1)
        watch.check(18, 0, 1, 1)
        watch.check(27, 0, 1, 2)

    def test_failure_only_is_not_progress(self):
        with self.assertRaises(RuntimeError):
            load.ProgressWatch(0, 10).check(10, 0, 0, 0)

    def test_success_requires_exact_workload_and_valid_samples(self):
        args = argparse.Namespace(workflows=2, tasks=10)
        report = {'submitted': 2, 'submission_errors': 0,
                  'workflow_metrics': {'negative_first_dispatch': 0, 'first_dispatch_samples': 2},
                  'observed': {'runs_created': 2, 'runs_succeeded': 2, 'tasks_completed': 20},
                  'attempt_metrics': {'scheduling_samples': 20, 'missing_eligible': 0,
                                      'negative_scheduling': 0, 'invalid_ordering': 0}}
        self.assertTrue(load.is_success(args, report))
        for key in ('missing_eligible', 'negative_scheduling', 'invalid_ordering'):
            report['attempt_metrics'][key] = 1
            self.assertFalse(load.is_success(args, report))
            report['attempt_metrics'][key] = 0
        report['observed']['runs_succeeded'] = 1
        self.assertFalse(load.is_success(args, report))

    def test_atomic_partial_report_replaces_previous_report(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'partial.json'
            load.save_report(path, {'complete': False, 'submitted': 2})
            load.save_report(path, {'complete': False, 'submitted': 3})
            self.assertEqual(3, json.loads(path.read_text())['submitted'])
            self.assertFalse(path.with_suffix('.json.tmp').exists())

    def test_setup_failure_preserves_partial_json_and_nonzero_exit(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'failed.json'
            with patch('sys.argv', ['load-test.py', '--output', str(path)]), \
                    patch.object(load.shutil, 'which', return_value=None), patch('builtins.print'):
                with self.assertRaises(SystemExit) as raised:
                    load.main()
            report = json.loads(path.read_text())
            self.assertEqual(1, raised.exception.code)
            self.assertFalse(report['complete'])
            self.assertIn('Docker unavailable', report['failure'])

    def test_sql_metrics_cover_all_attempts_without_clamping(self):
        with patch.object(load, 'sql', return_value='{}') as sql:
            load.attempt_metrics('00000000-0000-0000-0000-000000000000')
            query = sql.call_args.args[0]
        self.assertNotIn('current_attempt', query)
        self.assertIn('negative_scheduling', query)
        self.assertNotIn('greatest', query.lower())

    def run_fake_stack(self, path, observed, metrics):
        from contextlib import ExitStack
        with ExitStack() as stack:
            stack.enter_context(patch('sys.argv', ['load-test.py', '--workflows', '1', '--tasks', '1', '--output', str(path)]))
            stack.enter_context(patch.object(load.shutil, 'which', return_value='/fake/docker'))
            stack.enter_context(patch.object(load, 'compose', return_value=''))
            stack.enter_context(patch('verify_stack_ready.wait_ready'))
            stack.enter_context(patch.object(load.stack_fixtures, 'setup', return_value=('project', 'version', {})))
            stack.enter_context(patch.object(load.stack_fixtures, 'api', return_value={'id': 'id'}))
            stack.enter_context(patch.object(load, 'sql', return_value='1'))
            stack.enter_context(patch.object(load, 'observe', return_value=observed))
            stack.enter_context(patch.object(load, 'attempt_metrics', return_value=metrics))
            stack.enter_context(patch.object(load, 'workflow_metrics', return_value={'negative_first_dispatch': 0, 'first_dispatch_samples': 1}))
            stack.enter_context(patch.object(load, 'diagnostics', return_value={}))
            # platform may invoke subprocess on Windows; isolate metadata from the fake transport.
            stack.enter_context(patch.object(load.platform, 'platform', return_value='test-platform'))
            stack.enter_context(patch.object(load.platform, 'python_version', return_value='3.test'))
            stack.enter_context(patch.object(load.subprocess, 'run'))
            stack.enter_context(patch('builtins.print'))
            load.main()

    def test_complete_fake_run_writes_final_evidence(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'result.json'
            self.run_fake_stack(path,
                {'runs_created': 1, 'runs_terminal': 1, 'runs_succeeded': 1, 'tasks_completed': 1},
                {'scheduling_samples': 1, 'missing_eligible': 0, 'negative_scheduling': 0, 'invalid_ordering': 0})
            report = json.loads(path.read_text())
            self.assertTrue(report['complete'])
            self.assertEqual(1, report['submitted'])
            self.assertAlmostEqual(1 / report['elapsed_seconds'], report['task_completions_per_second'])

    def test_invalid_timestamps_fail_fake_run_and_retain_counts(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'result.json'
            with self.assertRaises(SystemExit):
                self.run_fake_stack(path,
                    {'runs_created': 1, 'runs_terminal': 1, 'runs_succeeded': 1, 'tasks_completed': 1},
                    {'scheduling_samples': 1, 'missing_eligible': 0, 'negative_scheduling': 1, 'invalid_ordering': 0})
            report = json.loads(path.read_text())
            self.assertFalse(report['complete'])
            self.assertEqual(1, report['attempt_metrics']['negative_scheduling'])

    def test_percentile_empty_and_tail(self):
        self.assertIsNone(load.percentile([], .5))
        self.assertEqual(100, load.percentile(list(range(1, 101)), .999))


if __name__ == '__main__':
    unittest.main()
