from pathlib import Path
import secrets
root=Path(__file__).resolve().parents[1]
env=root/'.env'
if not env.exists():raise SystemExit('Run scripts/init-env.py first')
values=dict(line.split('=',1) for line in env.read_text().splitlines() if '=' in line and not line.startswith('#'))
with env.open('a') as output:
    output.write('\n')
    for name in ['METRICS_TOKEN','GRAFANA_PASSWORD']:
        if not values.get(name):
            values[name]=secrets.token_urlsafe(48)
            output.write(f'{name}={values[name]}\n')
directory=root/'.runtime';directory.mkdir(exist_ok=True, mode=0o700);directory.chmod(0o700)
p=directory/'metrics_token';p.write_text(values['METRICS_TOKEN']);p.chmod(0o644)
p=directory/'grafana_password';p.write_text(values['GRAFANA_PASSWORD']);p.chmod(0o644)
print('Observability configured. Read GRAFANA_PASSWORD from your local .env; username admin.')
