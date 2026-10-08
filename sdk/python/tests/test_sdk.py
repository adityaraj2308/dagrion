import json
import threading
import unittest
from dagrion import Worker, TaskContext, NonRetryableError, Client
from dagrion.worker import Active

class FakeClient:
    def __init__(self):
        self.calls=[]
        self.terminal=False
        self.valid=True
    def request(self, method, path, body=None, headers=None):
        self.calls.append((method,path,body,headers))
        if path.endswith('/receipt'):
            return {'terminal':self.terminal}
        if path.endswith('/renew'):
            return {'accepted':self.valid}
        return {}

class FakeProducer:
    def __init__(self):self.messages=[]
    def produce(self,*args,**kwargs):self.messages.append((args,kwargs))
    def flush(self,timeout):return 0

class WorkerTests(unittest.TestCase):
    def setUp(self):
        self.client=FakeClient()
        self.worker=Worker('test','http://local','secret',client=self.client)
        self.worker.producer=FakeProducer()
        self.job={'attemptId':'attempt','taskRunId':'task','idempotencyKey':'task','input':{},'type':'Custom'}
    def task(self):
        task=Active(self.job);self.worker.active['attempt']=task;return task
    def test_arbitrary_handler(self):
        self.worker.handler('Custom')(lambda ctx:{'key':ctx.idempotency_key})
        task=self.task();self.worker._execute(task)
        self.assertTrue(task.result['success']);self.assertEqual('task',task.result['output']['key'])
    def test_duplicate_handler(self):
        self.worker.handler('Custom')(lambda ctx:{})
        with self.assertRaises(ValueError):self.worker.handler('Custom')(lambda ctx:{})
    def test_non_retryable_error(self):
        def fail(ctx):raise NonRetryableError('bad data')
        self.worker.handler('Custom')(fail)
        task=self.task();self.worker._execute(task)
        self.assertFalse(task.result['retryable'])
    def test_retryable_error(self):
        def fail(ctx):raise RuntimeError('temporary')
        self.worker.handler('Custom')(fail)
        task=self.task();self.worker._execute(task)
        self.assertTrue(task.result['retryable']);self.assertFalse(task.result['success'])
    def test_waits_for_database_receipt_after_kafka_publish(self):
        task=self.task();task.result={'success':True}
        self.worker._maintain_once();self.worker._maintain_once()
        self.assertIn('attempt',self.worker.active)
        self.assertEqual(2,len(self.worker.producer.messages))
        self.assertEqual(2,sum(path.endswith('/renew') for _,path,_,_ in self.client.calls))
    def test_terminal_receipt_releases_capacity(self):
        task=self.task();task.result={};self.client.terminal=True
        self.worker._maintain_once();self.assertNotIn('attempt',self.worker.active)
    def test_stale_attempt_stops_publication(self):
        task=self.task();task.result={};self.client.valid=False
        self.worker._maintain_once()
        self.assertTrue(task.cancelled.is_set());self.assertEqual([],self.worker.producer.messages)
    def test_invalid_output_is_non_retryable(self):
        self.worker.handler('Custom')(lambda ctx:[])
        task=self.task();self.worker._execute(task)
        self.assertFalse(task.result['retryable'])
    def test_oversized_output_is_non_retryable(self):
        self.worker.handler('Custom')(lambda ctx:{'data':'x'*70000})
        task=self.task();self.worker._execute(task)
        self.assertFalse(task.result['retryable'])
    def test_cooperative_cancellation(self):
        event=threading.Event();event.set()
        with self.assertRaises(RuntimeError):TaskContext(self.job,event).check_lease()
    def test_invalid_task_name(self):
        with self.assertRaises(ValueError):self.worker.handler('invalid.name')
    def test_concurrency_bounds(self):
        with self.assertRaises(ValueError):Worker('id','url','secret',concurrency=0)

    def test_shutdown_cancels_all_owned_handlers(self):
        task = self.task()
        self.worker._cancel_active()
        self.assertTrue(task.cancelled.is_set())
        self.assertIn('attempt', self.worker.active)

    def test_heartbeat_outage_retains_pending_result(self):
        task = self.task()
        task.result = {'success': True}
        def unavailable(*args, **kwargs):
            raise TimeoutError('backend unavailable')
        self.client.request = unavailable
        self.worker._maintain_once()
        self.assertIn('attempt', self.worker.active)
        self.assertEqual([], self.worker.producer.messages)
        self.assertFalse(task.cancelled.is_set())

if __name__=='__main__':unittest.main()
