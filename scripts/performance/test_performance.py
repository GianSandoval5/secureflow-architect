import unittest

from report import render
from run import exercise


class PerformanceTests(unittest.TestCase):
    def setUp(self):
        self.controls = []
        self.probes = []

    def run_load(self, action):
        return exercise(action, self.controls.append, lambda: self.probes.append("hit"))

    def test_recovery_order(self):
        reports, _ = self.run_load(lambda phase: phase)
        self.assertEqual(reports, ["baseline", "stress", "fallback", "recovered"])
        self.assertEqual(self.controls, ["pause", "unpause"])
        self.assertEqual(self.probes, ["hit", "hit"])

    def test_restore_redis_even_if_load_fails(self):
        def fail(phase):
            if phase == "fallback":
                raise RuntimeError("load failed")
        with self.assertRaises(RuntimeError):
            self.run_load(fail)
        self.assertEqual(self.controls, ["pause", "unpause"])

    def test_no_outage_on_failed_baseline(self):
        with self.assertRaises(RuntimeError):
            self.run_load(lambda phase: self.fail_load())
        self.assertEqual(self.controls, [])

    def fail_load(self):
        raise RuntimeError("baseline failed")

    def test_reports_reject_inconsistent_evidence(self):
        latency = {"count": 100, "p(95)": 11, "p(99)": 15}
        data = {"recovery_ms": 50, "profiles": [
            dict(phase=p, vus=12 if p == "stress" else 4, requests=200, elapsed_ms=10000, rps=20,
                 invalid=0, http_errors=0, exit_code=0, audit=latency, events=latency,
                 fills=0, fallback=100 if p == "fallback" else 0,
                 redis=0 if p == "fallback" else 100)
            for p in ("baseline", "stress", "fallback", "recovered")]}
        self.assertIn("800 solicitudes", render(data))
        for change in ({"vus": 1}, {"invalid": 1}, {"http_errors": 1}, {"rps": 0}, {"exit_code": 99},
                       {"requests": 205}, {"fallback": 0, "redis": 100}):
            with self.subTest(change=change):
                saved = data["profiles"][2]
                data["profiles"][2] = {**saved, **change}
                with self.assertRaises(ValueError):
                    render(data)
                data["profiles"][2] = saved
        data["profiles"].pop()
        with self.assertRaises(ValueError):
            render(data)


if __name__ == "__main__":
    unittest.main()
