// Verbindung zum Server: anmelden, angemeldet bleiben, Listen abgleichen. Dieselbe Schnittstelle benutzt die App.

const STORE = 'hamstern-session';
const POLL_MS = 5000;

/** Fehler mit dem Code und dem Text des Servers. status 0 = keine Verbindung. */
export class ServerError extends Error {
  constructor(status, code, message) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

async function call(path, { method = 'GET', body, token } = {}) {
  let response;
  try {
    response = await fetch(`/api/v1${path}`, {
      method, cache: 'no-store', body: body === undefined ? undefined : JSON.stringify(body),
      headers: { ...(body === undefined ? {} : { 'Content-Type': 'application/json' }), ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    });
    const text = await response.text();
    if (response.ok) return text ? JSON.parse(text) : null;
    let error = {};
    try { error = JSON.parse(text); } catch { /* Fehlerseite des Webservers davor */ }
    throw new ServerError(response.status, error.error ?? '', error.message ?? `Der Server antwortet nicht richtig (${response.status})`);
  } catch (error) {
    if (error instanceof ServerError) throw error;
    throw new ServerError(0, 'offline', 'Der Server ist nicht erreichbar');
  }
}

/** Die Anmeldung. Liegt im Speicher des Browsers, alle Fenster benutzen dieselbe. */
export class Session {
  constructor(onEnd) {
    this.onEnd = onEnd;
    addEventListener('storage', (event) => { if (event.key === STORE && !event.newValue) this.onEnd(); });
  }

  get data() {
    try { return JSON.parse(localStorage.getItem(STORE)); } catch { return null; }
  }

  get user() { return this.data?.user ?? null; }

  keep(tokens) {
    // Eine Minute Reserve, damit das Token nicht unterwegs abläuft.
    const { accessToken, refreshToken, expiresIn, user } = tokens;
    localStorage.setItem(STORE, JSON.stringify({ accessToken, refreshToken, user, until: Date.now() + (expiresIn - 60) * 1000 }));
  }

  async login(email, password) {
    this.keep(await call('/auth/login', { method: 'POST', body: { email, password } }));
  }

  async register(name, email, password, registrationCode, inviteCode) {
    this.keep(await call('/auth/register', { method: 'POST', body: { name, email, password, registrationCode: registrationCode || undefined, inviteCode: inviteCode || undefined } }));
  }

  async logout() {
    const refreshToken = this.data?.refreshToken;
    this.end();
    if (refreshToken) await call('/auth/logout', { method: 'POST', body: { refreshToken } }).catch(() => {});
  }

  end() {
    localStorage.removeItem(STORE);
    this.onEnd();
  }

  async token(rejected) {
    const usable = () => {
      const data = this.data;
      return data && data.accessToken !== rejected && data.until > Date.now() ? data.accessToken : null;
    };
    if (usable()) return usable();
    // Jedes Refresh-Token gilt nur einmal. Zwei Fenster dürfen deshalb nicht gleichzeitig erneuern.
    const renew = async () => {
      if (usable()) return usable();
      const data = this.data;
      if (!data) throw new ServerError(401, 'unauthorized', 'Nicht angemeldet');
      try {
        this.keep(await call('/auth/refresh', { method: 'POST', body: { refreshToken: data.refreshToken } }));
      } catch (error) {
        if (error.status === 401) this.end();
        throw error;
      }
      return this.data.accessToken;
    };
    return navigator.locks ? navigator.locks.request(STORE, renew) : renew();
  }

  async request(path, options = {}) {
    const token = await this.token();
    try {
      return await call(path, { ...options, token });
    } catch (error) {
      if (error.status !== 401) throw error;
      return call(path, { ...options, token: await this.token(token) });
    }
  }
}

/** Hält das Buch auf dem Stand des Servers. onStatus: 'saving', 'saved' oder 'offline'. */
export class Sync {
  constructor(session, book, { onChange, onStatus, onRejected }) {
    Object.assign(this, { session, book, onChange, onStatus, onRejected });
    this.revision = null;
    this.running = null;
    this.again = false;
    this.stopped = false;
    this.wake = () => { if (!document.hidden) this.poll(); };
    this.timer = setInterval(this.wake, POLL_MS);
    addEventListener('online', this.wake);
    document.addEventListener('visibilitychange', this.wake);
  }

  stop() {
    this.stopped = true;
    clearInterval(this.timer);
    removeEventListener('online', this.wake);
    document.removeEventListener('visibilitychange', this.wake);
  }

  /** Schickt Geändertes und holt den gemeinsamen Stand. Läuft schon einer, folgt danach noch einer. */
  run() {
    if (this.running) {
      this.again = true;
      return this.running;
    }
    this.running = this.exchange().finally(() => {
      this.running = null;
      if (this.again && !this.stopped) {
        this.again = false;
        this.run().catch(() => {});
      }
    });
    return this.running;
  }

  async exchange() {
    const sent = this.book.pending();
    if (sent.size) this.onStatus('saving');
    try {
      const document = await this.session.request('/sync', { method: 'POST', body: this.book.export(sent) });
      if (this.stopped) return;
      this.book.confirm(sent);
      this.book.load(document);
      this.revision = document.revision;
      this.onStatus(this.book.pending().size ? 'saving' : 'saved');
      this.onChange();
    } catch (error) {
      if (this.stopped) return;
      if (error.status === 400 || error.status === 422) {
        // Der Server will diese Änderung nicht. Noch einmal schicken hilft nicht, also gilt wieder sein Stand.
        this.book.confirm(sent);
        this.again = sent.size > 0;
        this.onRejected(error);
      } else {
        this.onStatus('offline');
      }
      throw error;
    }
  }

  async poll() {
    if (this.running || this.stopped) return;
    try {
      if (this.book.pending().size) return await this.run();
      const { revision } = await this.session.request('/sync/revision');
      if (this.stopped) return;
      if (revision !== this.revision) return await this.run();
      this.onStatus('saved');
    } catch {
      if (!this.stopped) this.onStatus('offline');
    }
  }
}
