import unittest
from guard import APP, check


class PlanTests(unittest.TestCase):
    def setUp(self):
        self.change = {"actions": ["create"], "after": {
            "template": [{"container": [{"image": "verified"}]}],
            "ingress": [{"allow_insecure_connections": False, "target_port": 8080}],
            "identity": [{"type": "UserAssigned"}],
        }}
        self.base = {"address": "registry", "change": {"actions": ["no-op"]}}
        self.plan = {"complete": True, "resource_changes": [
            self.base, {"address": APP, "change": self.change}]}

    def test_release(self):
        check(self.plan, "release", "verified")

    def test_platform_cannot_remove_app(self):
        with self.assertRaises(ValueError):
            check(self.plan, "platform", "")
        self.plan["resource_changes"].pop()
        self.base["change"]["actions"] = ["create"]
        check(self.plan, "platform", "")

    def test_replacement(self):
        self.change["actions"] = ["create", "delete"]
        with self.assertRaises(ValueError):
            check(self.plan, "release", "verified")

    def test_platform_drift(self):
        self.base["change"]["actions"] = ["update"]
        with self.assertRaises(ValueError):
            check(self.plan, "release", "verified")

    def test_different_image(self):
        with self.assertRaises(ValueError):
            check(self.plan, "release", "different")

    def test_insecure_ingress(self):
        self.change["after"]["ingress"][0]["allow_insecure_connections"] = True
        with self.assertRaises(ValueError):
            check(self.plan, "release", "verified")

    def test_incomplete(self):
        self.plan["complete"] = False
        with self.assertRaises(ValueError):
            check(self.plan, "release", "verified")


if __name__ == "__main__":
    unittest.main()
