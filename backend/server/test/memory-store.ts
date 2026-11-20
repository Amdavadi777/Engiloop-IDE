// In-memory Store for tests. Mirrors PgStore's behaviour, including cascading deletes.
import { randomUUID } from "node:crypto";
import type { EntitlementRow } from "../src/entitlement.ts";
import type { OtpRecord, Store, StoredEntitlement, User } from "../src/store.ts";

export class MemoryStore implements Store {
  otps = new Map<string, OtpRecord>();
  users = new Map<string, User>();
  sessions = new Map<string, { userId: string; expiresAt: Date }>();
  purchases = new Map<string, { userId: string; productId: string }>();
  entitlements = new Map<string, StoredEntitlement>();
  config: Record<string, unknown> = { min_version_code: 1, notice: null };

  async getOtp(email: string) { const r = this.otps.get(email); return r ? { ...r } : null; }
  async putOtp(r: OtpRecord) { this.otps.set(r.email, { ...r }); }
  async bumpOtpAttempts(email: string) {
    const r = this.otps.get(email);
    if (!r) return Number.MAX_SAFE_INTEGER;
    r.attempts++;
    return r.attempts;
  }
  async deleteOtp(email: string) { this.otps.delete(email); }

  async findOrCreateUser(email: string) {
    for (const u of this.users.values()) if (u.email === email) return u;
    const u = { id: randomUUID(), email };
    this.users.set(u.id, u);
    return u;
  }
  async userById(id: string) { return this.users.get(id) ?? null; }
  async deleteUser(id: string) {
    this.users.delete(id);
    this.entitlements.delete(id);
    for (const [k, s] of this.sessions) if (s.userId === id) this.sessions.delete(k);
    for (const [k, p] of this.purchases) if (p.userId === id) this.purchases.delete(k);
  }

  async createSession(userId: string, hash: string, expiresAt: Date) { this.sessions.set(hash, { userId, expiresAt }); }
  async rotateSession(oldHash: string, newHash: string, expiresAt: Date) {
    const s = this.sessions.get(oldHash);
    this.sessions.delete(oldHash);
    if (!s || s.expiresAt.getTime() <= Date.now()) return null;
    this.sessions.set(newHash, { userId: s.userId, expiresAt });
    return s.userId;
  }
  async deleteSession(hash: string) { this.sessions.delete(hash); }

  async purchaseOwner(token: string) { return this.purchases.get(token) ?? null; }
  async claimPurchase(token: string, userId: string, productId: string) {
    if (!this.purchases.has(token)) this.purchases.set(token, { userId, productId });
    return this.purchases.get(token)!.userId;
  }
  async deletePurchase(token: string, userId: string) {
    if (this.purchases.get(token)?.userId === userId) this.purchases.delete(token);
  }

  async getEntitlement(userId: string) { return this.entitlements.get(userId) ?? null; }
  async putEntitlement(userId: string, row: EntitlementRow, token: string) { this.entitlements.set(userId, { ...row, purchase_token: token }); }

  async appConfig() { return this.config; }
  async sweep() {}
}
