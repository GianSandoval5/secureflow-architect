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
