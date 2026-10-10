import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('init_env', Path(__file__).parents[1] / 'init-env.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class EnvironmentTests(unittest.TestCase):
    def test_existing_credentials_are_never_overwritten(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / '.env'
            path.write_text('existing credentials')
            with self.assertRaises(SystemExit):
                module.initialize(directory)
            self.assertEqual(path.read_text(), 'existing credentials')

    def test_generated_secrets_are_distinct_and_private(self):
        with tempfile.TemporaryDirectory() as directory, patch('builtins.print'):
            module.initialize(directory)
            path = Path(directory) / '.env'
            values = dict(line.split('=', 1) for line in path.read_text().splitlines())
            self.assertEqual(set(values), {'DB_PASSWORD', 'JWT_SECRET', 'WORKER_SECRET'})
            self.assertEqual(len(set(values.values())), 3)
            self.assertTrue(all(len(value) >= 32 for value in values.values()))
            if os.name == 'posix':
                self.assertEqual(path.stat().st_mode & 0o777, 0o600)
