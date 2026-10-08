# Python examples

The generic SDK lives in `sdk/python`. `examples.py` registers a data pipeline and video demo.
The data pipeline validates and normalizes documents, computes deterministic hashed vectors,
stores an index in SQLite, checks it, and publishes a deduplicated metadata row. Hashing vectors
are a reproducible baseline, not a pretrained ML model. All Python demo replicas must share
`/data/index.sqlite` for this demonstration's side-effect deduplication; production uses a durable
shared database/provider. Video steps simulate processing and are labelled `simulated: true`.

Run `docker compose --profile python up --build -d`, then `python3 scripts/demo-pipelines.py ml`
or `python3 scripts/demo-pipelines.py video`. See `docs/SDK.md` to register your own handlers.
