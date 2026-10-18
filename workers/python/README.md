# Python worker

The generic SDK is in `sdk/python`. `worker.py` registers the real `Sha256Text` handler.
It requires user input containing a `text` string and returns the UTF-8 SHA-256 digest.
Invalid input is non-retryable. Startup creates no account, project or workflow.

Run `docker compose --profile python up --build -d`. Add application handlers through the SDK;
see [worker integration](../../docs/SDK.md). Fleet secrets and Kafka access are trusted private
infrastructure, separate from project API keys. Never expose the broker publicly.
