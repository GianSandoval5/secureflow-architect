"""Build a GitHub job summary only from complete, internally consistent k6 measurements."""
import math

PHASES = {"baseline": "Base", "stress": "Estrés", "fallback": "Redis en pausa",
          "recovered": "Recuperación"}


PROFILES = {"baseline": 4, "stress": 12, "fallback": 4, "recovered": 4}


def render(summary):
    rows = summary["profiles"]
    if [r["phase"] for r in rows] != list(PHASES):
        raise ValueError("Missing or out-of-order phases")
    lines = [
        "## SecureFlow · k6",
        "",
        "Sesiones independientes de una cuenta de prueba. Latencias en milisegundos.",
        "",
        "| Fase | VU | HTTP | Solicitudes/s | Auditoría p95 | p99 | Eventos p95 | p99 |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
    ]
    for row in rows:
        n = row["audit"]["count"]
        if (row["vus"] != PROFILES[row["phase"]] or row["elapsed_ms"] <= 0
                or row["exit_code"] or row["invalid"] or row["http_errors"] or n < 100
                or n != row["events"]["count"] or row["requests"] != 2 * n
                or row["redis"] + row["fills"] + row["fallback"] != n
                or row["fallback"] != (n if row["phase"] == "fallback" else 0)):
            raise ValueError("Invalid responses, sample count or cache source")
        if not math.isclose(row["rps"], 1000 * row["requests"] / row["elapsed_ms"], rel_tol=0.001):
            raise ValueError("Inconsistent throughput")
        values = [row[name][stat] for name in ("audit", "events") for stat in ("p(95)", "p(99)")]
        if not all(math.isfinite(x) and x >= 0 for x in values):
            raise ValueError("Invalid latency")
        lines.append(f"| {PHASES[row['phase']]} | {row['vus']} | {row['requests']} | "
                     f"{row['rps']:.2f} | " + " | ".join(f"{v:.2f}" for v in values) + " |")
    lines += ["", f"**{sum(r['requests'] for r in rows)} solicitudes** sin errores HTTP ni respuestas "
              f"inválidas. Primera lectura verificada desde Redis a los {summary['recovery_ms']} ms "
              "de solicitar su reanudación.", ""]
    return "\n".join(lines)


if __name__ == "__main__":
    import json
    from pathlib import Path
    import sys

    print(render(json.loads(Path(sys.argv[1]).read_text())))
