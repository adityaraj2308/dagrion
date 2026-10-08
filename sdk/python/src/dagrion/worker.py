import concurrent.futures
import dataclasses
import json
import logging
import signal
import threading
import time
import uuid
from .client import Client

log = logging.getLogger("dagrion.worker")


class NonRetryableError(Exception):
    pass


@dataclasses.dataclass
class TaskContext:
    job: dict
    cancelled: threading.Event

    @property
    def input(self):
        return self.job["input"]

    @property
    def dependencies(self):
        return self.job.get("dependencies", {})

    @property
    def idempotency_key(self):
        return self.job["idempotencyKey"]

    def check_lease(self):
        if self.cancelled.is_set():
            raise RuntimeError("Lease lost; stop cooperative work")


@dataclasses.dataclass
class Active:
    job: dict
    cancelled: threading.Event = dataclasses.field(default_factory=threading.Event)
    result: dict | None = None


class Worker:
    def __init__(self, worker_id, base_url, secret, bootstrap="localhost:9092",
                 group="dagrion-python-v2", concurrency=4, client=None):
        if not 1 <= concurrency <= 100:
            raise ValueError("concurrency must be 1-100")
        self.id = worker_id
        self.session = str(uuid.uuid4())
        self.client = client or Client(base_url, worker_secret=secret)
        self.bootstrap = bootstrap
        self.group = group
        self.concurrency = concurrency
        self.handlers = {}
        self.active = {}
        self.lock = threading.Lock()
        self.stop = threading.Event()
        self.maintenance_stop = threading.Event()
        self.producer = None

    def handler(self, task_type):
        import re
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,80}", task_type):
            raise ValueError("Invalid task type")
        def register(function):
            if task_type in self.handlers:
                raise ValueError("Duplicate task type")
            self.handlers[task_type] = function
            return function
        return register

    def _post(self, path, body):
        return self.client.request("POST", "/internal/workers" + path, body)

    def _ownership(self, attempt):
        return {"attemptId": attempt, "workerId": self.id, "sessionId": self.session}

    def _execute(self, task):
        success, retryable, error, output = True, True, "", {}
        try:
            output = self.handlers[task.job["type"]](TaskContext(task.job, task.cancelled))
            if not isinstance(output, dict):
                raise NonRetryableError("Handler must return a dict")
            if len(json.dumps(output, allow_nan=False).encode()) > 65536:
                raise NonRetryableError("Output exceeds 64 KiB")
        except Exception as failure:
            success = False
            retryable = not isinstance(failure, NonRetryableError)
            error = str(failure)[:4000]
            output = {}
            log.warning("Handler failed: %s", task.job["attemptId"], exc_info=True)
        task.result = {**self._ownership(task.job["attemptId"]), "success": success,
                       "retryable": retryable, "output": output, "error": error}

    def _maintain_once(self):
        try:
            self._post(f"/{self.id}/heartbeat", {"sessionId": self.session})
        except Exception:
            log.warning("Heartbeat unavailable", exc_info=True)
            return
        with self.lock:
            snapshot = list(self.active.items())
        for attempt, task in snapshot:
            try:
                if task.result is not None and self._post("/receipt", self._ownership(attempt))["terminal"]:
                    with self.lock:
                        self.active.pop(attempt, None)
                    continue
                if not self._post("/renew", self._ownership(attempt))["accepted"]:
                    task.cancelled.set()
                    if task.result is not None:
                        with self.lock:
                            self.active.pop(attempt, None)
                    continue
                if task.result is not None:
                    # Repeated publication is intentional until the database receipt is terminal.
                    self.producer.produce("dagrion.results", key=task.job["taskRunId"],
                                          value=json.dumps(task.result, allow_nan=False))
                    if self.producer.flush(3) != 0:
                        log.warning("Result delivery pending: %s", attempt)
            except Exception:
                log.warning("Lease/result maintenance failed: %s", attempt, exc_info=True)

    def _maintain(self):
        while not self.maintenance_stop.is_set():
            self._maintain_once()
            self.maintenance_stop.wait(3)

    def _cancel_active(self):
        with self.lock:
            snapshot = list(self.active.values())
        for task in snapshot:
            task.cancelled.set()

    def run(self):
        from confluent_kafka import Consumer, Producer, KafkaException, TopicPartition
        if not self.handlers:
            raise ValueError("Register at least one handler")
        self._post("/register", {"workerId": self.id, "sessionId": self.session,
                                 "supportedTypes": list(self.handlers)})
        consumer = Consumer({"bootstrap.servers": self.bootstrap, "group.id": self.group,
                             "enable.auto.commit": False, "enable.auto.offset.store": False,
                             "auto.offset.reset": "earliest"})
        try:
            self.producer = Producer({"bootstrap.servers": self.bootstrap, "acks": "all",
                                      "enable.idempotence": True})
        except Exception:
            consumer.close()
            raise
        executor = concurrent.futures.ThreadPoolExecutor(max_workers=self.concurrency)
        heartbeat = threading.Thread(target=self._maintain, daemon=True)
        heartbeat.start()
        if threading.current_thread() is threading.main_thread():
            signal.signal(signal.SIGTERM, lambda *_: self.stop.set())
            signal.signal(signal.SIGINT, lambda *_: self.stop.set())
        consumer.subscribe(["dagrion.tasks." + kind for kind in self.handlers])
        try:
            while not self.stop.is_set():
                with self.lock:
                    full = len(self.active) >= self.concurrency
                assigned = consumer.assignment()
                if assigned:
                    (consumer.pause if full else consumer.resume)(assigned)
                message = consumer.poll(0.2)
                if message is None:
                    continue
                if message.error():
                    raise KafkaException(message.error())
                with self.lock:
                    full = len(self.active) >= self.concurrency
                if full:
                    consumer.seek(TopicPartition(message.topic(), message.partition(), message.offset()))
                    continue
                job = json.loads(message.value())
                attempt = job["attemptId"]
                if self._post("/claim", self._ownership(attempt))["accepted"]:
                    task = Active(job)
                    with self.lock:
                        self.active[attempt] = task
                    executor.submit(self._execute, task)
                consumer.commit(message=message, asynchronous=False)
        finally:
            end = time.monotonic() + 25
            while self.active and time.monotonic() < end:
                time.sleep(0.1)
            self._cancel_active()
            self.maintenance_stop.set()
            heartbeat.join(timeout=3)
            executor.shutdown(wait=False, cancel_futures=True)
            consumer.close()
            self.producer.flush(3)
            try:
                self._post(f"/{self.id}/offline", {"sessionId": self.session})
            except Exception:
                log.warning("Offline report unavailable", exc_info=True)
