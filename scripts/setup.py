"""Create local credentials without replacing an existing environment."""
import os
import secrets
from pathlib import Path

env = Path(__file__).resolve().parents[1] / ".env"
keys = ["POSTGRES_PASSWORD", "KC_BOOTSTRAP_ADMIN_PASSWORD"] + [
    f"SF_{user}_PASSWORD" for user in ("ANA", "BRUNO", "CARLA", "DIEGO")
]
try:
    fd = os.open(env, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
except FileExistsError:
    print("Se conservó el archivo .env existente.")
else:
    with os.fdopen(fd, "w") as output:
        for name in keys:
            print(f"{name}={secrets.token_hex(16)}", file=output)
    print("Credenciales locales guardadas en .env. No compartas el archivo.")

directory = env.parent / ".secrets"
directory.mkdir(mode=0o700, exist_ok=True)
for key in ("vault-root", "rotator", "grafana.env"):
    try:
        fd = os.open(directory / key, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    except FileExistsError:
        continue
    with os.fdopen(fd, "w") as output:
        if key == "grafana.env":
            output.write("GF_SECURITY_ADMIN_PASSWORD=")
        output.write(secrets.token_hex(32))
    print(f"Se creó .secrets/{key} para el laboratorio. No compartas este archivo.")
