const clamp = (n, min = -100, max = 100) => Math.max(min, Math.min(max, n));

export class RelationshipStore {
  constructor() {
    this.players = new Map();
  }

  get(name) {
    const key = String(name || "").toLowerCase();
    if (!this.players.has(key)) {
      this.players.set(key, { name, trust: 0, warmth: 0, hostility: 0, events: [], lastSeen: Date.now() });
    }
    const profile = this.players.get(key);
    profile.lastSeen = Date.now();
    return profile;
  }

  record(name, event, delta = {}) {
    const p = this.get(name);
    p.trust = clamp(p.trust + (delta.trust || 0));
    p.warmth = clamp(p.warmth + (delta.warmth || 0));
    p.hostility = clamp(p.hostility + (delta.hostility || 0), 0, 100);
    p.events.push({ at: new Date().toISOString(), event: String(event).slice(0, 240) });
    if (p.events.length > 30) p.events.shift();
    return p;
  }

  summary(name) {
    const p = this.get(name);
    return { name: p.name, trust: p.trust, warmth: p.warmth, hostility: p.hostility, recentEvents: p.events.slice(-5) };
  }
}
