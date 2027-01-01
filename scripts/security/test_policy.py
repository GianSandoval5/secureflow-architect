"""Use synthetic inventories only. No privileged containers are created."""
from copy import deepcopy
import unittest

from policy import check_runtime, inventory


class SecurityPolicyTests(unittest.TestCase):
    def setUp(self):
        self.container = {
            "Image": "build", "State": {"Running": True},
            "Config": {"User": "10001:10001", "Env": ["VAULT_ADDR=http://vault:8200"]},
            "HostConfig": {"Privileged": False, "ReadonlyRootfs": True, "CapDrop": ["ALL"],
                           "SecurityOpt": ["no-new-privileges:true"]},
            "Mounts": [{"Destination": "/identity", "RW": False}],
        }
        self.report = {
            "Metadata": {"ImageID": "build"},
            "Results": [
                {"Class": "os-pkgs", "Packages": [{"Name": "alpine-baselayout"}]},
                {"Type": "jar", "Packages": [
                    {"Name": "pe.secureflow:secureflow"}, {"Name": "org.springframework.boot:spring-boot"},
                    {"Name": "org.apache.kafka:kafka-clients"}]},
            ],
        }
        self.sbom = {"bomFormat": "CycloneDX", "components": [
            {"name": "secureflow"}, {"name": "spring-boot"}, {"name": "kafka-clients"},
            {"name": "alpine-baselayout"}]}

    def test_valid_baseline(self):
        check_runtime(self.container, "build")
        self.assertFalse(inventory(self.report, self.sbom, "build")["blocked"])

    def test_privilege_regressions(self):
        for obj, key, value in [
            ("HostConfig", "Privileged", True), ("HostConfig", "ReadonlyRootfs", False),
            ("HostConfig", "CapAdd", ["SYS_ADMIN"]), ("HostConfig", "CapDrop", []),
            ("HostConfig", "SecurityOpt", []), ("Config", "User", "0"),
            ("Config", "Env", ["VAULT_TOKEN=fixture"]), ("State", "Running", False),
        ]:
            sample = deepcopy(self.container)
            sample[obj][key] = value
            with self.subTest(key=key), self.assertRaises(ValueError):
                check_runtime(sample, "build")
        self.container["Mounts"][0]["RW"] = True
        with self.assertRaises(ValueError):
            check_runtime(self.container, "build")

    def test_image_mismatch(self):
        with self.assertRaises(ValueError):
            check_runtime(self.container, "other")
        with self.assertRaises(ValueError):
            inventory(self.report, self.sbom, "other")

    def test_empty_or_partial_inventory(self):
        for results in ([], self.report["Results"][:1], self.report["Results"][1:]):
            with self.assertRaises(ValueError):
                inventory(dict(self.report, Results=results), self.sbom, "build")
        with self.assertRaises(ValueError):
            inventory(self.report, dict(self.sbom, components=[]), "build")

    def test_severity_threshold_in_both_layers(self):
        for layer in self.report["Results"]:
            for severity, block in (("MEDIUM", False), ("HIGH", True), ("CRITICAL", True)):
                layer["Vulnerabilities"] = [{"Severity": severity}]
                self.assertEqual(inventory(self.report, self.sbom, "build")["blocked"], block)
            del layer["Vulnerabilities"]


if __name__ == "__main__":
    unittest.main()
