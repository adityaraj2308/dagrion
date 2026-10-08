import json
import urllib.request
import urllib.error


class ApiError(Exception):
    def __init__(self, status, body):
        super().__init__(f"HTTP {status}: {body}")
        self.status = status


class Client:
    """No implicit submission retry: reuse the same key after an ambiguous response."""
    def __init__(self, base_url, api_key=None, token=None, worker_secret=None):
        self.base = base_url.rstrip("/")
        self.headers = {"Content-Type": "application/json"}
        if api_key:
            self.headers["X-API-Key"] = api_key
        if token:
            self.headers["Authorization"] = "Bearer " + token
        if worker_secret:
            self.headers["X-Worker-Secret"] = worker_secret

    def request(self, method, path, body=None, headers=None):
        data = None if body is None else json.dumps(body, allow_nan=False).encode()
        request = urllib.request.Request(self.base + "/api" + path, data=data, method=method,
                                         headers={**self.headers, **(headers or {})})
        try:
            with urllib.request.urlopen(request, timeout=3) as response:
                raw = response.read()
                return json.loads(raw) if raw else {}
        except urllib.error.HTTPError as error:
            raise ApiError(error.code, error.read().decode()) from error

    @classmethod
    def login(cls, base_url, email, password):
        token = cls(base_url).request("POST", "/auth/login", {"email": email, "password": password})["token"]
        return cls(base_url, token=token)

    def submit(self, project, version, inputs, idempotency_key, **options):
        return self.request("POST", f"/projects/{project}/runs",
                            {"versionId": version, "input": inputs, **options},
                            {"Idempotency-Key": idempotency_key})["id"]

    def status(self, run):
        return self.request("GET", "/runs/" + run)

    def cancel(self, run):
        return self.request("POST", f"/runs/{run}/cancel", {})
