import demo
import sys
import os
import uuid

kind = sys.argv[1] if len(sys.argv) > 1 else "ml"
project, _, credentials = demo.setup()
if kind == "ml":
    names = ["ValidateDataset", "Preprocess", "GenerateEmbeddings", "BuildIndex", "Evaluate", "Publish"]
    dependencies = {name: [] if i == 0 else [names[i-1]] for i, name in enumerate(names)}
    inputs = {"documents": ["Durable execution survives crashes", "Idempotency protects external effects"]}
else:
    names = ["ValidateUpload", "Transcode1080p", "Transcode720p", "GenerateThumbnail", "ContentModeration", "StoreAssets", "NotifyUser"]
    dependencies = {names[0]: [], **{name: [names[0]] for name in names[1:4]}, names[4]: names[1:4], names[5]: [names[4]], names[6]: [names[5]]}
    inputs = {"assetId": "video-" + str(uuid.uuid4())}
definition = demo.api(f"/projects/{project}/definitions", {"name": kind + " pipeline"})["id"]
version = demo.api(f"/definitions/{definition}/versions", {"tasks": [
    {"key": n, "type": n, "dependsOn": dependencies[n], "timeoutSeconds": 120,
     "retry": {"maxAttempts": 4, "initialDelay": 1000, "multiplier": 2, "maxDelay": 10000, "jitter": 0.2}} for n in names]})["id"]
run = demo.start(project, version, **inputs)
if not os.environ.get("CI"):
    print("Demo account:", credentials)
result = demo.wait_for(lambda: (r if (r := demo.api('/runs/' + run))['status'] != 'RUNNING' else None), label=kind + ' completion')
print(result)
assert result['status'] == 'SUCCEEDED'
