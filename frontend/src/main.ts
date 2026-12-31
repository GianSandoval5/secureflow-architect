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
}
interface Report {
  batch: string;
  matches: number;
  differences: number;
}
class HttpFailure extends Error {
  constructor(readonly status: number) {
    super();
  }
}

@Component({ selector: "sf-app", standalone: true, templateUrl: "./app.html" })
class Console implements OnInit, OnDestroy {
  private auth = new Keycloak({
    url: "http://localhost:8180",
    realm: "secureflow",
    clientId: "secureflow-web",
  });
  private timer?: number;
  private reportTimer?: number;
  private home = location.origin + "/";
  profile = signal<Profile | null>(null);
  entries = signal<Entry[]>([]);
  events = signal<Audit[]>([]);
  report = signal<Report | null>(null);
  busy = signal(true);
  message = signal("");
  error = signal("");
  tab = signal("requests");
  filter = signal("ALL");
  roles = { analyst: "Analista", reviewer: "Supervisor", auditor: "Auditor" };
  labels: Record<string, string> = {
    PENDING: "Pendiente",
    APPROVED: "Aprobada",
    DENIED: "Rechazada",
    REVOKED: "Revocada",
    EXPIRED: "Vencida",
    REQUESTED: "Solicitud creada",
    ACCESSED: "Lectura permitida",
    BLOCKED: "Lectura bloqueada",
  };
  async ngOnInit() {
    try {
      const active = await this.auth.init({
        pkceMethod: "S256",
        checkLoginIframe: false,
        redirectUri: this.home,
      });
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
    this.entries.set([]);
    this.events.set([]);
    this.message.set("");
  }
  async login() {
    await this.auth.login({ redirectUri: this.home });
  }
  async logout() {
    this.reset();
    await this.auth.logout({ redirectUri: this.home });
  }
  private async api<T>(path: string, data?: object): Promise<T> {
    await this.auth.updateToken(20);
    const response = await fetch("/api" + path, {
      method: data ? "POST" : "GET",
      cache: "no-store",
      headers: {
        Authorization: "Bearer " + this.auth.token,
        ...(data ? { "Content-Type": "application/json" } : {}),
      },
      body: data ? JSON.stringify(data) : undefined,
    });
    if (!response.ok) throw new HttpFailure(response.status);
    return response.status === 204 ? (undefined as T) : response.json();
  }
  private handle(e: unknown) {
    const status = e instanceof HttpFailure ? e.status : 0;
    if (status === 401) this.reset();
    this.report.set(null);
    this.error.set(
      (
        {
          401: "Sesión vencida. Vuelve a ingresar.",
          403: "Acceso denegado. Revisa tu perfil y la vigencia del permiso.",
          404: "La solicitud no está disponible en tu sede.",
          409: "La solicitud ya cambió o tienes otro permiso abierto.",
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
    const rows = await this.api<Entry[]>("/requests");
    if (!this.profile()) return;
    this.entries.set(rows);
    if (!this.count("APPROVED")) this.report.set(null);
    if (this.profile()?.role === "auditor")
      this.events.set(await this.api<Audit[]>("/audit"));
  }
  show(name: string) {
    this.tab.set(name);
    this.filter.set("ALL");
    this.error.set("");
    this.message.set("");
    this.report.set(null);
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
