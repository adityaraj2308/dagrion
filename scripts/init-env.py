#!/usr/bin/env python3
"""Generate local-only credentials without overwriting an existing environment."""
import os
from pathlib import Path
import secrets


def initialize(root):
    path = Path(root) / '.env'
    content = ''.join(f'{key}={secrets.token_urlsafe(48)}\n'
                      for key in ['DB_PASSWORD', 'JWT_SECRET', 'WORKER_SECRET'])
    try:
        descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:
        raise SystemExit('.env already exists; refusing to overwrite credentials') from None
    with os.fdopen(descriptor, 'w') as output:
        output.write(content)
    print('Created .env. Run docker compose up --build -d')


if __name__ == '__main__':
    initialize(Path(__file__).resolve().parents[1])
