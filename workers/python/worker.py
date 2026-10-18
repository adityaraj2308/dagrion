"""Real text hashing worker; no generated records or simulated side effects."""
import hashlib
import os
import uuid
from dagrion import Worker, NonRetryableError

worker = Worker(os.getenv('WORKER_ID', 'python-' + str(uuid.uuid4())),
                os.getenv('BACKEND_URL', 'http://localhost:8080'), os.environ['WORKER_SECRET'],
                os.getenv('KAFKA_BOOTSTRAP', 'localhost:9092'),
                concurrency=int(os.getenv('WORKER_CONCURRENCY', '4')))

@worker.handler('Sha256Text')
def sha256_text(context):
    value = context.input.get('text')
    if not isinstance(value, str):
        raise NonRetryableError('Input must contain a text string')
    context.check_lease()
    return {'sha256': hashlib.sha256(value.encode('utf-8')).hexdigest()}

if __name__ == '__main__':
    worker.run()
