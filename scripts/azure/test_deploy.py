"""Run the real deployment shell against temporary CLI doubles. No Azure account."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).with_name("deploy.sh").resolve()
IMAGE_ID = "sha256:" + "1" * 64
DIGEST = "sha256:" + "2" * 64
IMAGE = "sfstagingacr.azurecr.io/secureflow@" + DIGEST
STUB = """#!/usr/bin/env bash
set -eu
echo "${0##*/} $1 ${2:-}" >> "$RUNNER_TEMP/calls"
case "${0##*/}:$1" in
  terraform:-chdir=infra/azure)
    case "$2" in
      init|plan|apply) ;;
      output) echo sfstagingacr.azurecr.io ;;
      show) echo "$PLAN" ;;
      *) exit 1 ;;
    esac ;;
  docker:load|docker:tag|docker:pull|az:acr) ;;
  docker:image) echo "$RETURNED_ID" ;;
  docker:push) echo "test: digest: $DIGEST size: 521" ;;
  az:containerapp) echo "$REVISION" ;;
  *) exit 2 ;;
esac
"""


class DeploymentTests(unittest.TestCase):
    def simulate(self, mode, **overrides):
        with tempfile.TemporaryDirectory() as tmp:
            for cli in ("terraform", "az", "docker"):
                path = Path(tmp, cli)
                path.write_text(STUB)
                path.chmod(0o700)
            template = {"containers": [{"image": IMAGE}]}
            revision = {"properties": {"provisioningState": "Succeeded", "latestRevisionName": "one",
                                       "latestReadyRevisionName": "one", "template": template}}
            app = {"template": [{"container": template["containers"]}],
                   "ingress": [{"target_port": 8080, "allow_insecure_connections": False}],
                   "identity": [{"type": "UserAssigned"}]}
            change = {"address": "azurerm_container_app.secureflow[0]" if mode == "release" else "registry",
                      "change": {"actions": ["create"], "after": app}}
            env = dict(PATH=tmp + os.pathsep + os.defpath, RUNNER_TEMP=tmp, MODE=mode,
                       TF_VAR_platform=json.dumps({"suffix": "staging", "resource_group": "rg"}),
                       STATE_ACCOUNT="mock", STATE_CONTAINER="mock", SERVICES="{}",
                       GITHUB_EVENT_NAME="workflow_dispatch", GITHUB_REF="refs/heads/main",
                       GITHUB_SHA="test", GITHUB_RUN_ID="1", GITHUB_RUN_ATTEMPT="1",
                       CONFIRM="APPLY-SECUREFLOW", AZURE_ENABLED="true", IMAGE_ID=IMAGE_ID,
                       RETURNED_ID=IMAGE_ID, DIGEST=DIGEST, REVISION=json.dumps(revision),
                       PLAN=json.dumps({"complete": True, "resource_changes": [change]}))
            result = subprocess.run(["bash", str(SCRIPT)], cwd=SCRIPT.parents[2],
                                    env={**env, **overrides}, capture_output=True, text=True, timeout=8)
            calls = Path(tmp, "calls")
            return result, calls.read_text() if calls.exists() else ""

    def test_platform_without_upload(self):
        result, calls = self.simulate("platform")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("terraform -chdir=infra/azure apply", calls)
        self.assertNotIn("docker", calls)

    def test_release_and_ready_revision(self):
        result, calls = self.simulate("release")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("docker pull " + IMAGE, calls)
        self.assertIn("Ready revision verified: " + IMAGE, result.stdout)

    def test_wrong_local_image_never_pushed(self):
        result, calls = self.simulate("release", RETURNED_ID="different")
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("docker push", calls)
        self.assertNotIn(" apply", calls)

    def test_refuse_unapproved_runs_before_any_cli(self):
        for key, value in [("GITHUB_REF", "refs/heads/test"), ("GITHUB_EVENT_NAME", "push"),
                           ("AZURE_ENABLED", "false"), ("CONFIRM", "")]:
            with self.subTest(key=key):
                result, calls = self.simulate("platform", **{key: value})
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(calls, "")


if __name__ == "__main__":
    unittest.main()
