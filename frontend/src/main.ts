import { Component, OnDestroy, OnInit, signal } from "@angular/core";
import { bootstrapApplication } from "@angular/platform-browser";
import Keycloak from "keycloak-js";

interface Profile {
  name: string;
  role: "analyst" | "reviewer" | "auditor";
  site: string;
}
interface Entry {
  id: number;
  owner: string;
  purpose: string;
  state: string;
  minutes: number;
  created: string;
  expires: string | null;
}
interface Audit {
  id: number;
  time: string;
  actor: string;
  action: string;
  requestId: number | null;
  policyReason: string | null;
}
interface AccessPolicy {
  site: string;
  activeSessions: number;
  maxMinutes: number;
  restriction: string | null;
}
interface Device {
  id: string;
  browser: string | null;
  current: boolean;
  started: string;
  lastAccess: string;
}
interface CredentialStatus {
  healthy: boolean;
  lastCheck: string;
  rotations: number;
}
interface SecuritySummary {
  blocked: number;
  successful: number;
  closures: number;
  alerts: { actor: string; attempts: number; lastAttempt: string }[];
}
interface EventReport {
  status: {
    total: number;
    processed: number;
    retried: number;
    duplicates: number;
  };
  counters: { action: string; hits: number }[];
  source: "REDIS" | "POSTGRES" | "FALLBACK";
}
interface Report {
  batch: string;
  matches: number;
  differences: number;
}
class HttpFailure extends Error {
  constructor(readonly status: number, readonly reason: string | null = null) {
    super();
  }
}

@Component({ selector: "sf-app", standalone: true, templateUrl: "./app.html" })
class Console implements OnInit, OnDestroy {
  private auth!: Keycloak;
  loginReady = signal(false);
  private timer?: number;
  private reportTimer?: number;
  private home = location.origin + "/";
  profile = signal<Profile | null>(null);
  entries = signal<Entry[]>([]);
  devices = signal<Device[]>([]);
  pipeline = signal<EventReport | null>(null);
  sources = {
    REDIS: "Redis",
    POSTGRES: "PostgreSQL",
    FALLBACK: "PostgreSQL · Redis sin conexión",
  };
  credentials = signal<CredentialStatus | null>(null);
  summary = signal<SecuritySummary | null>(null);
  confirming = signal<string | null>(null);
  events = signal<Audit[]>([]);
  report = signal<Report | null>(null);
  busy = signal(true);
  message = signal("");
  error = signal("");
  tab = signal("requests");
  filter = signal("ALL");
  roles = { analyst: "Analista", reviewer: "Supervisor", auditor: "Auditor" };
  policy = signal<AccessPolicy | null>(null);
  reasons: Record<string, string> = {
    MULTIPLE_SESSIONS: "Hay varias sesiones abiertas. Conserva una sola desde Mis sesiones.",
    SITE_SUSPENDED: "El acceso al informe está suspendido en tu sede.",
    DURATION_LIMIT: "La duración supera el límite actual de tu sede.",
    NO_POLICY: "Tu sede no tiene una política configurada.",
  };
  auditReasons: Record<string, string> = {
    MULTIPLE_SESSIONS: "Varias sesiones activas",
    SITE_SUSPENDED: "Sede suspendida",
    DURATION_LIMIT: "Duración superior al límite",
    NO_POLICY: "Sin política de sede",
  };
  labels: Record<string, string> = {
    PENDING: "Pendiente",
    APPROVED: "Aprobada",
    DENIED: "Rechazada",
    REVOKED: "Revocada",
    EXPIRED: "Vencida",
    REQUESTED: "Solicitud creada",
    REQUEST_BLOCKED: "Solicitud bloqueada",
    APPROVAL_BLOCKED: "Aprobación bloqueada",
    ACCESSED: "Lectura permitida",
    REMOTE_LOGOUT: "Cierre remoto",
    BLOCKED: "Lectura bloqueada",
  };
  async ngOnInit() {
    try {
      const config = await fetch("/auth/config", { cache: "no-store" });
      if (!config.ok) throw new Error("Identity configuration unavailable");
      const { keycloak } = await config.json();
      this.auth = new Keycloak({
        url: keycloak,
        realm: "secureflow",
        clientId: "secureflow-web",
      });
      const active = await this.auth.init({
        pkceMethod: "S256",
        checkLoginIframe: false,
        redirectUri: this.home,
      });
      this.loginReady.set(true);
      if (active) {
        this.auth.onAuthRefreshError = () => this.reset();
        const me = await this.api<Profile>("/me");
        this.profile.set(me);
        if (me.role === "auditor") this.tab.set("audit");
        await this.refresh();
        this.timer = window.setInterval(() => {
          if (!document.hidden && !this.busy() && this.profile())
            void this.run();
        }, 20000);
      }
    } catch (e) {
      this.handle(e);
    } finally {
      this.busy.set(false);
    }
  }
  ngOnDestroy() {
    clearInterval(this.timer);
    clearTimeout(this.reportTimer);
  }
  private reset() {
    this.ngOnDestroy();
    this.profile.set(null);
    this.report.set(null);
    this.policy.set(null);
    this.entries.set([]);
    this.events.set([]);
    this.devices.set([]);
    this.summary.set(null);
    this.pipeline.set(null);
    this.confirming.set(null);
    this.message.set("");
  }
  async login() {
    await this.auth.login({ redirectUri: this.home });
  }
  async logout() {
    this.reset();
    await this.auth.logout({ redirectUri: this.home });
  }
  private async api<T>(
    path: string,
    data?: object,
    method = data ? "POST" : "GET",
  ): Promise<T> {
    await this.auth.updateToken(20);
    const response = await fetch("/api" + path, {
      method,
      cache: "no-store",
      headers: {
        Authorization: "Bearer " + this.auth.token,
        ...(data ? { "Content-Type": "application/json" } : {}),
      },
      body: data ? JSON.stringify(data) : undefined,
    });
    if (!response.ok) throw new HttpFailure(response.status, response.headers.get("X-Policy-Reason"));
    return response.status === 204 ? (undefined as T) : response.json();
  }
  private handle(e: unknown) {
    this.policy.set(null);
    const status = e instanceof HttpFailure ? e.status : 0;
    if (status === 401) {
      this.reset();
      this.auth.clearToken();
    }

    this.confirming.set(null);
    this.report.set(null);
    if (e instanceof HttpFailure && e.status === 403 && e.reason && this.reasons[e.reason]) {
      this.error.set("Acceso denegado. " + this.reasons[e.reason]);
      return;
    }
    this.error.set(
      (
        {
          401: "Sesión vencida. Vuelve a ingresar.",
          403: "Acceso denegado. Revisa tu perfil y la vigencia del permiso.",
          404: "La solicitud no está disponible en tu sede.",
          409: "La solicitud ya cambió o tienes otro permiso abierto.",
          503: "No se pudo verificar la sesión en Keycloak. Revisa el servicio y la configuración de la fase 2.",
          400: "Verifica el motivo y la duración solicitados.",
        } as Record<number, string>
      )[status] ||
        "No se pudo conectar. Comprueba los servicios y vuelve a intentarlo.",
    );
  }
  async run(task?: () => Promise<void>) {
    if (this.busy()) return;
    this.busy.set(true);
    if (task) {
      this.message.set("");
      this.error.set("");
    }
    try {
      if (task) await task();
      await this.refresh();
    } catch (e) {
      this.handle(e);
    } finally {
      this.busy.set(false);
    }
  }
  private async refresh() {
    if (this.tab() === "policy") {
      this.policy.set(await this.api<AccessPolicy>("/security/policy"));
      return;
    }
    if (this.tab() === "sessions") {
      const sessions = await this.api<Device[]>("/security/sessions");
      this.devices.set(
        sessions.sort((a, b) => Number(b.current) - Number(a.current)),
      );
      if (!sessions.some((d) => d.id === this.confirming()))
        this.confirming.set(null);
      return;
    }
    if (this.tab() === "events") {
      this.pipeline.set(await this.api<EventReport>("/security/events"));
      return;
    }
    if (this.tab() === "security") {
      this.summary.set(await this.api<SecuritySummary>("/security/summary"));
      this.credentials.set(await this.api<CredentialStatus>("/security/credentials"));
      return;
    }
    const rows = await this.api<Entry[]>("/requests");
    if (!this.profile()) return;
    this.entries.set(rows);
    if (!this.count("APPROVED")) this.report.set(null);
    if (this.tab() === "audit")
      this.events.set(await this.api<Audit[]>("/audit"));
  }
  reload() {
    this.message.set("");
    this.error.set("");
    return this.run();
  }
  endSession(id: string) {
    if (id !== this.confirming()) return;
    this.confirming.set(null);
    return this.run(async () => {
      await this.api<void>(
        "/security/sessions/" + encodeURIComponent(id),
        undefined,
        "DELETE",
      );
      this.message.set("Sesión remota cerrada. Tu sesión actual sigue activa.");
    });
  }
  show(name: string) {
    if (this.busy()) return;
    this.confirming.set(null);
    this.summary.set(null);
    this.pipeline.set(null);
    this.policy.set(null);
    this.devices.set([]);
    this.tab.set(name);
    this.filter.set("ALL");
    this.error.set("");
    this.message.set("");
    this.report.set(null);
    void this.run();
  }
  count(state: string) {
    return this.entries().filter((r) => r.state === state).length;
  }
  rows() {
    return this.entries().filter(
      (r) => this.filter() === "ALL" || r.state === this.filter(),
    );
  }
  date(value: string) {
    return new Date(value).toLocaleString("es-PE", {
      day: "2-digit",
      month: "short",
      hour: "2-digit",
      minute: "2-digit",
      hour12: false,
      timeZone: "America/Lima",
    });
  }
  create(event: Event, form: HTMLFormElement) {
    event.preventDefault();
    const fields = new FormData(form);
    return this.run(async () => {
      await this.api("/requests", {
        purpose: String(fields.get("purpose")).trim(),
        minutes: Number(fields.get("minutes")),
      });
      this.message.set("Solicitud enviada a supervisión.");
      this.filter.set("ALL");
      form.reset();
    });
  }
  decide(id: number, action: string) {
    return this.run(async () => {
      await this.api("/requests/" + id + "/" + action, {});
      this.message.set("Decisión registrada para la solicitud #" + id + ".");
    });
  }
  read() {
    return this.run(async () => {
      const report = await this.api<Report>("/reconciliation");
      if (!this.profile()) return;
      this.report.set(report);
      clearTimeout(this.reportTimer);
      this.reportTimer = window.setTimeout(() => this.report.set(null), 15000);
    });
  }
}
bootstrapApplication(Console).catch(() => {
  document.body.textContent = "No se pudo iniciar SecureFlow.";
});
