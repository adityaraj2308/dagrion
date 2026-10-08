#!/usr/bin/env python3
from pathlib import Path
import secrets
p=Path(__file__).resolve().parents[1]/'.env'
if p.exists():
    raise SystemExit('.env already exists; refusing to overwrite credentials')
p.write_text(''.join(f'{key}={secrets.token_urlsafe(48)}\n' for key in ['DB_PASSWORD','JWT_SECRET','WORKER_SECRET']))
p.chmod(0o600)
print('Created .env. Run docker compose up --build -d')
