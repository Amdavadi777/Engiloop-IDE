// MySQL / MariaDB store (cPanel, aaPanel, phpMyAdmin hosting). Same behaviour as PgStore.
// All times are stored in UTC (see mysqlPool), whatever the server's time zone is.
import { randomUUID } from "node:crypto";
import mysql, { type Pool } from "mysql2/promise";
import type { EntitlementRow } from "./entitlement.ts";
import type { OtpRecord, Store, StoredEntitlement, User } from "./store.ts";

export class MysqlStore implements Store {
  pool: Pool;
  constructor(pool: Pool) { this.pool = pool; }

  async getOtp(email: string): Promise<OtpRecord | null> {
    const [rows] = await this.pool.execute<any[]>("SELECT * FROM otp_codes WHERE email = ?", [email]);
    const r = rows[0];
    return r ? {
      email: r.email,
      codeHash: r.code_hash,
      expiresAt: new Date(r.expires_at),
      attempts: Number(r.attempts),
      lastSentAt: new Date(r.last_sent_at),
      windowStartedAt: new Date(r.window_started_at),
      sendsInWindow: Number(r.sends_in_window),
    } : null;
  }

  async putOtp(r: OtpRecord): Promise<void> {
    await this.pool.execute(
      `INSERT INTO otp_codes (email, code_hash, expires_at, attempts, last_sent_at, window_started_at, sends_in_window)
       VALUES (?, ?, ?, ?, ?, ?, ?)
       ON DUPLICATE KEY UPDATE code_hash = VALUES(code_hash), expires_at = VALUES(expires_at),
         attempts = VALUES(attempts), last_sent_at = VALUES(last_sent_at),
         window_started_at = VALUES(window_started_at), sends_in_window = VALUES(sends_in_window)`,
      [r.email, r.codeHash, r.expiresAt, r.attempts, r.lastSentAt, r.windowStartedAt, r.sendsInWindow],
    );
  }

  async bumpOtpAttempts(email: string): Promise<number> {
    await this.pool.execute("UPDATE otp_codes SET attempts = attempts + 1 WHERE email = ?", [email]);
    const [rows] = await this.pool.execute<any[]>("SELECT attempts FROM otp_codes WHERE email = ?", [email]);
    return rows[0]?.attempts != null ? Number(rows[0].attempts) : Number.MAX_SAFE_INTEGER;
  }

  async deleteOtp(email: string): Promise<void> {
    await this.pool.execute("DELETE FROM otp_codes WHERE email = ?", [email]);
  }

  async findOrCreateUser(email: string): Promise<User> {
    const [existing] = await this.pool.execute<any[]>("SELECT id, email FROM users WHERE email = ?", [email]);
    if (existing[0]) return { id: existing[0].id, email: existing[0].email };
    const id = randomUUID();
    await this.pool.execute("INSERT IGNORE INTO users (id, email) VALUES (?, ?)", [id, email]);
    const [u] = await this.pool.execute<any[]>("SELECT id, email FROM users WHERE email = ?", [email]);
    return { id: u[0].id, email: u[0].email };
  }

  async userById(id: string): Promise<User | null> {
    const [rows] = await this.pool.execute<any[]>("SELECT id, email FROM users WHERE id = ?", [id]);
    return rows[0] ? { id: rows[0].id, email: rows[0].email } : null;
  }

  async deleteUser(id: string): Promise<void> {
    await this.pool.execute("DELETE FROM users WHERE id = ?", [id]);
  }

  async createSession(userId: string, tokenHash: string, expiresAt: Date): Promise<void> {
    await this.pool.execute("INSERT INTO sessions (token_hash, user_id, expires_at) VALUES (?, ?, ?)", [tokenHash, userId, expiresAt]);
  }

  async rotateSession(oldHash: string, newHash: string, expiresAt: Date): Promise<string | null> {
    const conn = await this.pool.getConnection();
    try {
      await conn.beginTransaction();
      const [rows] = await conn.execute<any[]>("SELECT user_id FROM sessions WHERE token_hash = ? AND expires_at > ? FOR UPDATE", [oldHash, new Date()]);
      const userId: string | undefined = rows[0]?.user_id;
      if (userId) {
        await conn.execute("DELETE FROM sessions WHERE token_hash = ?", [oldHash]);
        await conn.execute("INSERT INTO sessions (token_hash, user_id, expires_at) VALUES (?, ?, ?)", [newHash, userId, expiresAt]);
      }
      await conn.commit();
      return userId ?? null;
    } catch (e) {
      await conn.rollback();
      throw e;
    } finally {
      conn.release();
    }
  }

  async deleteSession(tokenHash: string): Promise<void> {
    await this.pool.execute("DELETE FROM sessions WHERE token_hash = ?", [tokenHash]);
  }

  async purchaseOwner(token: string): Promise<{ userId: string; productId: string } | null> {
    const [rows] = await this.pool.execute<any[]>("SELECT user_id, product_id FROM purchases WHERE purchase_token = ?", [token]);
    return rows[0] ? { userId: rows[0].user_id as string, productId: rows[0].product_id as string } : null;
  }

  async claimPurchase(token: string, userId: string, productId: string): Promise<string> {
    await this.pool.execute(
      "INSERT IGNORE INTO purchases (purchase_token, user_id, product_id) VALUES (?, ?, ?)",
      [token, userId, productId],
    );
    const owner = await this.purchaseOwner(token);
    return owner!.userId;
  }

  async deletePurchase(token: string, userId: string): Promise<void> {
    await this.pool.execute("DELETE FROM purchases WHERE purchase_token = ? AND user_id = ?", [token, userId]);
  }

  async getEntitlement(userId: string): Promise<StoredEntitlement | null> {
    const [rows] = await this.pool.execute<any[]>(
      "SELECT tier, product_id, state, expires_at, auto_renewing, purchase_token FROM entitlements WHERE user_id = ?",
      [userId],
    );
    const r = rows[0];
    return r ? {
      tier: r.tier,
      product_id: r.product_id,
      state: r.state,
      expires_at: r.expires_at ? new Date(r.expires_at).toISOString() : null,
      auto_renewing: Boolean(r.auto_renewing),
      purchase_token: r.purchase_token,
    } : null;
  }

  async putEntitlement(userId: string, row: EntitlementRow, purchaseToken: string): Promise<void> {
    await this.pool.execute(
      `INSERT INTO entitlements (user_id, tier, product_id, state, expires_at, auto_renewing, purchase_token, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(3))
       ON DUPLICATE KEY UPDATE tier = VALUES(tier), product_id = VALUES(product_id), state = VALUES(state),
         expires_at = VALUES(expires_at), auto_renewing = VALUES(auto_renewing),
         purchase_token = VALUES(purchase_token), updated_at = UTC_TIMESTAMP(3)`,
      // DATETIME columns don't accept ISO strings like "2026-12-20T00:00:00.000Z", so pass a Date.
      [userId, row.tier, row.product_id, row.state, row.expires_at ? new Date(row.expires_at) : null, row.auto_renewing ? 1 : 0, purchaseToken],
    );
  }

  async appConfig(): Promise<Record<string, unknown>> {
    const [rows] = await this.pool.execute<any[]>("SELECT `key`, `value` FROM app_config");
    const result: Record<string, unknown> = {};
    for (const r of rows) {
      result[r.key] = typeof r.value === "string" ? JSON.parse(r.value) : r.value;
    }
    return result;
  }

  async sweep(now: Date): Promise<void> {
    await this.pool.execute("DELETE FROM otp_codes WHERE expires_at < ? AND window_started_at < DATE_SUB(?, INTERVAL 1 HOUR)", [now, now]);
    await this.pool.execute("DELETE FROM sessions WHERE expires_at < ?", [now]);
  }
}

export async function migrateMysql(pool: Pool, log: (m: string) => void = () => {}): Promise<void> {
  const tables = [
    `CREATE TABLE IF NOT EXISTS users (
      id VARCHAR(36) PRIMARY KEY,
      email VARCHAR(255) NOT NULL UNIQUE,
      created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;`,

    `CREATE TABLE IF NOT EXISTS otp_codes (
      email VARCHAR(255) PRIMARY KEY,
      code_hash VARCHAR(255) NOT NULL,
      expires_at DATETIME(3) NOT NULL,
      attempts INT NOT NULL DEFAULT 0,
      last_sent_at DATETIME(3) NOT NULL,
      window_started_at DATETIME(3) NOT NULL,
      sends_in_window INT NOT NULL DEFAULT 1
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;`,

    `CREATE TABLE IF NOT EXISTS sessions (
      token_hash VARCHAR(255) PRIMARY KEY,
      user_id VARCHAR(36) NOT NULL,
      created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
      expires_at DATETIME(3) NOT NULL,
      INDEX sessions_user_idx (user_id),
      FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;`,

    `CREATE TABLE IF NOT EXISTS entitlements (
      user_id VARCHAR(36) PRIMARY KEY,
      tier VARCHAR(32) NOT NULL DEFAULT 'FREE',
      product_id VARCHAR(255),
      state VARCHAR(64),
      expires_at DATETIME(3),
      auto_renewing TINYINT(1) NOT NULL DEFAULT 0,
      purchase_token TEXT,
      updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
      FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;`,

    `CREATE TABLE IF NOT EXISTS purchases (
      purchase_token VARCHAR(1024) CHARACTER SET ascii PRIMARY KEY,
      user_id VARCHAR(36) NOT NULL,
      product_id VARCHAR(255) NOT NULL,
      created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
      INDEX purchases_user_idx (user_id),
      FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;`,

    `CREATE TABLE IF NOT EXISTS app_config (
      \`key\` VARCHAR(128) PRIMARY KEY,
      \`value\` JSON NOT NULL
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;`,

    `INSERT IGNORE INTO app_config (\`key\`, \`value\`) VALUES
      ('min_version_code', '1'),
      ('notice', 'null');`
  ];

  for (const sql of tables) {
    await pool.query(sql);
  }
  log("MySQL schema checked and ready.");
}

/** A pool that reads and writes DATETIME values as UTC, so a server in another time zone (e.g. IST) can't shift expiry times. */
export function mysqlPool(url: string): Pool {
  return mysql.createPool({ uri: url.replace(/^mysql2:/, "mysql:"), timezone: "Z", connectionLimit: 10 });
}
