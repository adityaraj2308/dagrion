"""Only test fixtures read the development mailbox; runtime never exposes tokens."""
import json
import io
import unittest
from unittest.mock import patch
import stack_fixtures

class MailFixtureTests(unittest.TestCase):
    def test_reads_only_matching_recipient_and_actual_verification_message(self):
        responses = [
            {'messages': [{'ID': 'other'}, {'ID': 'mine'}]},
            {'To': [{'Address': 'other@example.test'}], 'Text': '#verify=wrong'},
            {'To': [{'Address': 'owner@example.test'}], 'Text': 'http://localhost:3000/#verify=test-only-token\n'},
        ]
        with patch('urllib.request.urlopen', side_effect=lambda *a, **kw: io.BytesIO(json.dumps(responses.pop(0)).encode())):
            self.assertEqual('test-only-token', stack_fixtures.verification_token('owner@example.test'))
    def test_empty_inbox_is_pending_not_a_verification_bypass(self):
        with patch('urllib.request.urlopen', return_value=io.BytesIO(b'{"messages":[]}')):
            self.assertIsNone(stack_fixtures.verification_token('owner@example.test'))
    def test_reset_link_is_not_consumed_as_verification(self):
        responses = [{'messages': [{'ID': 'mine'}]}, {'To': [{'Address': 'owner@example.test'}], 'Text': '#reset=test-only'}]
        with patch('urllib.request.urlopen', side_effect=lambda *a, **kw: io.BytesIO(json.dumps(responses.pop(0)).encode())):
            self.assertIsNone(stack_fixtures.verification_token('owner@example.test'))
