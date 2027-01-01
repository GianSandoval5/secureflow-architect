// Bounded, read-only workload for the local throwaway stack after scripts/browser.py.
import http from "k6/http";
import { check, sleep } from "k6";
import { Counter, Trend } from "k6/metrics";

const phase = __ENV.SF_PHASE;
const profiles = {
  baseline: [4, 15],
  stress: [12, 20],
  fallback: [4, 20],
  recovered: [4, 15],
};
if (__ENV.SF_DISPOSABLE !== "1" || !Object.hasOwn(profiles, phase)) {
  throw new Error("An isolated SecureFlow test and known phase are required");
}
const [vus, seconds] = profiles[phase];
const sessions = JSON.parse(__ENV.SF_SESSIONS);
if (sessions.length !== vus || new Set(sessions).size !== vus) {
  throw new Error("Each virtual user requires a separate test session");
}
const degraded = phase === "fallback";
const timings = { audit: new Trend("audit_ms", true), events: new Trend("events_ms", true) };
const sources = { REDIS: new Counter("redis_hits"), POSTGRES: new Counter("cache_fills"),
                  FALLBACK: new Counter("fallback_hits") };
const failures = new Counter("invalid_responses");
const budget = ["p(95)<1000", "p(99)<2000"];

export const options = {
  scenarios: { reads: { executor: "constant-vus", vus, duration: seconds + "s", gracefulStop: "10s" } },
  maxRedirects: 0,
  summaryTrendStats: ["med", "p(95)", "p(99)", "count"],
  thresholds: {
    http_req_failed: ["rate==0"],
    iterations: ["count>=100"],
    invalid_responses: ["count==0"],
    audit_ms: budget,
    events_ms: degraded ? ["p(95)<1500", "p(99)<3000"] : budget,
    [degraded ? "fallback_hits" : "redis_hits"]: ["count>=100"],
  },
};

// Piura has 11 events after the replay. Lima's separate event must never appear.
const expected = { BLOCKED: 4, REQUESTED: 2, APPROVED: 1, ACCESSED: 1,
                   REVOKED: 1, DENIED: 1, REMOTE_LOGOUT: 1 };
function matches(counts) {
  return Object.keys(counts).length === 7 &&
         Object.keys(expected).every(action => counts[action] === expected[action]);
}

function audit(body) {
  if (!Array.isArray(body) || body.length !== 11 || new Set(body.map(x => x.id)).size !== 11)
    return false;
  const counts = {};
  for (const event of body) {
    if (!["ana", "bruno"].includes(event.actor)) return false;
    counts[event.action] = (counts[event.action] || 0) + 1;
  }
  return matches(counts);
}

function events(body) {
  const { status, counters, source } = body;
  if (!Object.hasOwn(sources, source)) return false;
  sources[source].add(1);
  return status.total === 11 && status.processed === 11 && counters.length === 7 &&
         matches(Object.fromEntries(counters.map(c => [c.action, c.hits]))) &&
         (degraded ? source === "FALLBACK" : source !== "FALLBACK");
}

function read(name, path, valid) {
  const res = http.get("http://127.0.0.1:8080/api/" + path, {
    headers: { Authorization: sessions[__VU - 1] }, timeout: "4s", redirects: 0,
  });
  timings[name].add(res.timings.duration);
  let ok = false;
  try {
    ok = res.status === 200 && valid(res.json());
  } catch (_) {
    // A malformed response fails the run. Never print headers or bodies.
  }
  check(res, { [name + " matches Piura fixture"]: () => ok });
  failures.add(ok ? 0 : 1);
}

export default function () {
  read("audit", "audit", audit);
  read("events", "security/events", events);
  sleep(0.1);
}

export function handleSummary(data) {
  const metrics = data.metrics;
  const count = key => metrics[key]?.values.count || 0;
  return { stdout: JSON.stringify({
    phase, vus, seconds, elapsed_ms: data.state.testRunDurationMs,
    requests: count("http_reqs"), rps: metrics.http_reqs.values.rate,
    invalid: count("invalid_responses"), http_errors: metrics.http_req_failed.values.passes,
    audit: metrics.audit_ms.values, events: metrics.events_ms.values,
    redis: count("redis_hits"), fills: count("cache_fills"), fallback: count("fallback_hits"),
  }) + "\n" };
}
