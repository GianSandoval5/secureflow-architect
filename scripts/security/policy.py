"""Validate Trivy inventory, SBOM and the actual SecureFlow runtime, without dumping env."""
import json
import sys
from collections import Counter
from pathlib import Path


def check_runtime(container, expected_id):
    config, host = container["Config"], container["HostConfig"]
    if (container["Image"] != expected_id or not container["State"]["Running"]
            or config["User"] != "10001:10001" or host["Privileged"]
            or not host["ReadonlyRootfs"] or host.get("CapAdd")
            or "ALL" not in (host.get("CapDrop") or [])
            or not {"no-new-privileges", "no-new-privileges:true"}.intersection(host.get("SecurityOpt") or [])):
        raise ValueError("Unexpected image, user or container privileges")
    if any(item.split("=", 1)[0] in {"POSTGRES_PASSWORD", "VAULT_TOKEN", "GF_SECURITY_ADMIN_PASSWORD"}
           for item in config["Env"]):
        raise ValueError("Administrative credentials in application environment")
    if not any(m["Destination"] == "/identity" and not m["RW"] for m in container["Mounts"]):
        raise ValueError("The AppRole identity must be mounted read-only")


def inventory(report, sbom, expected_id):
    if report["Metadata"]["ImageID"] != expected_id:
        raise ValueError("The scanned image does not match the built image")
    os_packages, java_packages = set(), set()
    severities = Counter()
    for result in report["Results"]:
        if result.get("Class") == "os-pkgs":
            os_packages.update(p["Name"] for p in result["Packages"])
        if result.get("Type") == "jar":
            java_packages.update(p["Name"] for p in result["Packages"])
        for issue in result.get("Vulnerabilities", []):
            severity = issue["Severity"]
            if severity not in {"UNKNOWN", "LOW", "MEDIUM", "HIGH", "CRITICAL"}:
                raise ValueError("Invalid severity")
            severities[severity] += 1
    required = {"pe.secureflow:secureflow", "org.springframework.boot:spring-boot", "org.apache.kafka:kafka-clients"}
    if not os_packages or not required.issubset(java_packages):
        raise ValueError("Incomplete OS or Java inventory")
    components = {component["name"] for component in sbom["components"]}
    if (sbom["bomFormat"] != "CycloneDX" or not components.intersection(os_packages)
            or not {name.split(":")[1] for name in required}.issubset(components)):
        raise ValueError("Incomplete CycloneDX SBOM")
    return {"image": expected_id, "os_packages": len(os_packages), "java_packages": len(java_packages),
            "sbom_components": len(sbom["components"]), "findings": dict(severities),
            "blocked": bool(severities["HIGH"] or severities["CRITICAL"])}


if __name__ == "__main__":
    if sys.argv[1] == "runtime":
        check_runtime(json.load(sys.stdin)[0], sys.argv[2])
        print("OK: running image, non-root, no capabilities, no-new-privileges and read-only mounts")
    elif sys.argv[1] == "inventory":
        directory = Path(sys.argv[3])
        summary = inventory(json.loads((directory / "trivy.json").read_text()),
                            json.loads((directory / "sbom.cdx.json").read_text()), sys.argv[2])
        text = json.dumps(summary, indent=2)
        (directory / "summary.json").write_text(text + "\n")
        print(text)
        if summary["blocked"]:
            raise SystemExit("HIGH or CRITICAL findings in the application image")
    else:
        raise SystemExit("Expected runtime or inventory")
