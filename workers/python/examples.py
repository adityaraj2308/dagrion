"""Small real data pipeline plus an explicitly simulated video orchestration demo."""
import hashlib
import json
import logging
import math
import os
import sqlite3
import time
import uuid
from dagrion import Worker, NonRetryableError

class JsonFormatter(logging.Formatter):
    def format(self, record):
        value = {'timestamp': self.formatTime(record), 'level': record.levelname,
                 'logger': record.name, 'message': record.getMessage()}
        if record.exc_info:
            value['exception'] = self.formatException(record.exc_info)
        return json.dumps(value)

handler = logging.StreamHandler()
handler.setFormatter(JsonFormatter())
logging.basicConfig(level=logging.INFO, handlers=[handler])
worker = Worker(os.getenv("WORKER_ID", "python-" + str(uuid.uuid4())),
                os.getenv("BACKEND_URL", "http://localhost:8080"), os.environ["WORKER_SECRET"],
                os.getenv("KAFKA_BOOTSTRAP", "localhost:9092"), concurrency=int(os.getenv("WORKER_CONCURRENCY", "4")))

def previous(ctx):
    return next(iter(ctx.dependencies.values()))

@worker.handler("ValidateDataset")
def validate(ctx):
    documents = ctx.input.get("documents", [])
    if not documents or len(documents) > 30 or not all(isinstance(x, str) and len(x) <= 1000 for x in documents):
        raise NonRetryableError("Supply 1-30 documents, at most 1000 characters each")
    return {"documents": documents}

@worker.handler("Preprocess")
def preprocess(ctx):
    return {"documents": [" ".join(doc.lower().split()) for doc in previous(ctx)["documents"]]}

@worker.handler("GenerateEmbeddings")
def embeddings(ctx):
    # A reproducible hashing baseline, not a pretrained semantic embedding model.
    vectors = []
    for document in previous(ctx)["documents"]:
        vector = [0.0] * 16
        for token in document.split():
            vector[int(hashlib.sha256(token.encode()).hexdigest(), 16) % 16] += 1
        norm = math.sqrt(sum(x*x for x in vector)) or 1
        vectors.append([x/norm for x in vector])
    return {"vectors": vectors}

@worker.handler("BuildIndex")
def index(ctx):
    ctx.check_lease()
    path = os.getenv("INDEX_DB", "/data/index.sqlite")
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with sqlite3.connect(path, timeout=15) as db:
        db.execute("CREATE TABLE IF NOT EXISTS indexes(effect_key TEXT PRIMARY KEY, vectors TEXT NOT NULL)")
        db.execute("INSERT OR IGNORE INTO indexes VALUES(?,?)", (ctx.idempotency_key, json.dumps(previous(ctx)["vectors"])))
        count = len(json.loads(db.execute("SELECT vectors FROM indexes WHERE effect_key=?", (ctx.idempotency_key,)).fetchone()[0]))
    return {"indexId": ctx.idempotency_key, "count": count}

@worker.handler("Evaluate")
def evaluate(ctx):
    value = previous(ctx)
    if value["count"] == 0:
        raise NonRetryableError("Empty index")
    return {**value, "nonEmptyCheckPassed": True}

@worker.handler("Publish")
def publish(ctx):
    # Publishing is a transactionally deduplicated metadata row in the same demo database.
    value = previous(ctx)
    with sqlite3.connect(os.getenv("INDEX_DB", "/data/index.sqlite"), timeout=15) as db:
        db.execute("CREATE TABLE IF NOT EXISTS publications(effect_key TEXT PRIMARY KEY, index_id TEXT NOT NULL)")
        db.execute("INSERT OR IGNORE INTO publications VALUES(?,?)", (ctx.idempotency_key, value["indexId"]))
    return {"publishedIndex": value["indexId"], "effectId": ctx.idempotency_key}

for kind in ["ValidateUpload", "Transcode1080p", "Transcode720p", "GenerateThumbnail", "ContentModeration", "StoreAssets", "NotifyUser"]:
    def video(ctx, task_type=kind):
        time.sleep(min(5, max(0, ctx.input.get("delayMs", 200) / 1000)))
        ctx.check_lease()
        return {"step": task_type, "assetId": ctx.input.get("assetId", "demo-video"),
                "simulated": True, "effectId": ctx.idempotency_key}
    worker.handler(kind)(video)

if __name__ == "__main__":
    worker.run()
