// Entry point: `node src/main.ts` (Node 22.18+ runs TypeScript directly).
// `node src/main.ts --migrate-only` applies database migrations and exits.
import { createServer } from "node:http";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import pg from "pg";
import mysql from "mysql2/promise";
import { createApp } from "./app.ts";
import { loadConfig } from "./config.ts";
import { GooglePlay, NoPlay } from "./google.ts";
import { LogMailer, SmtpMailer } from "./mail.ts";
import { PgStore, migrate, type Store } from "./store.ts";
import { MysqlStore, migrateMysql } from "./mysql-store.ts";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const log = (m: string) => console.log(`${new Date().toISOString()} ${m}`);

async function main() {
  const config = loadConfig();
  let store: Store;
  let closeDb = async () => {};
  const isMysql = config.databaseUrl.startsWith("mysql://") || config.databaseUrl.startsWith("mysql2://");

  if (isMysql) {
    const pool = mysql.createPool(config.databaseUrl);
    await migrateMysql(pool, log);
    if (process.argv.includes("--migrate-only")) { await pool.end(); return; }
    store = new MysqlStore(pool);
    closeDb = async () => { await pool.end(); };
  } else {
    const pool = new pg.Pool({ connectionString: config.databaseUrl, max: 10 });
    await migrate(pool, join(root, "migrations"), log);
    if (process.argv.includes("--migrate-only")) { await pool.end(); return; }
    store = new PgStore(pool);
    closeDb = async () => { await pool.end(); };
  }
  const mailer = config.smtpUrl ? new SmtpMailer(config.smtpUrl, config.mailFrom) : new LogMailer();
  if (mailer instanceof SmtpMailer) {
    mailer.verify().then(() => log("SMTP connection OK"), (e) => log(`WARNING: SMTP check failed: ${e instanceof Error ? e.message : e}`));
  } else {
    log("WARNING: DEV_LOG_CODES is on; sign-in codes are printed here, not emailed.");
  }
  if (!config.serviceAccount) log("WARNING: no Google service account; purchases cannot be verified until one is set.");
  if (!config.rtdnSecret) log("WARNING: RTDN_SECRET is not set; Play notifications are refused.");

  const handler = createApp({
    store,
    play: config.serviceAccount ? new GooglePlay(config.serviceAccount) : new NoPlay(),
    mailer,
    jwtSecret: config.jwtSecret,
    packageName: config.packageName,
    rtdnSecret: config.rtdnSecret,
    trustProxy: config.trustProxy,
    publicDir: join(root, "public"),
    log,
  });
  const server = createServer({ requestTimeout: 30_000, headersTimeout: 15_000 }, (req, res) => { void handler(req, res); });
  server.listen(config.port, config.host, () => log(`EngiLoop backend listening on ${config.host}:${config.port}`));

  const sweep = setInterval(() => { store.sweep(new Date()).catch((e) => log(`sweep failed: ${e.message}`)); }, 3600_000);
  sweep.unref();

  const stop = (signal: string) => {
    log(`${signal}: shutting down`);
    clearInterval(sweep);
    server.close(() => { closeDb().finally(() => process.exit(0)); });
    setTimeout(() => process.exit(1), 10_000).unref();
  };
  process.on("SIGTERM", () => stop("SIGTERM"));
  process.on("SIGINT", () => stop("SIGINT"));
}

main().catch((e) => {
  console.error(e instanceof Error ? e.message : e);
  process.exit(1);
});
