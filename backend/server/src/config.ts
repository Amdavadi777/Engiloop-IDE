// Settings come from environment variables (see .env.example). Bad settings stop the server at start.
import { readFileSync } from "node:fs";
import type { ServiceAccount } from "./google.ts";

export interface Config {
  host: string;
  port: number;
  databaseUrl: string;
  jwtSecret: string;
  packageName: string;
  rtdnSecret: string;
  serviceAccount: ServiceAccount | null;
  smtpUrl: string;
  mailFrom: string;
  /** Print codes to the log instead of emailing them (refused when NODE_ENV=production). */
  devLogCodes: boolean;
  trustProxy: boolean;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): Config {
  const problems: string[] = [];
  const need = (k: string) => {
    const v = env[k]?.trim();
    if (!v) problems.push(`${k} is not set`);
    return v ?? "";
  };
  const production = env.NODE_ENV === "production";

  const jwtSecret = need("JWT_SECRET");
  if (jwtSecret && jwtSecret.length < 32) problems.push("JWT_SECRET must be at least 32 characters (use: openssl rand -hex 32)");

  const devLogCodes = env.DEV_LOG_CODES === "true";
  if (devLogCodes && production) problems.push("DEV_LOG_CODES must not be used with NODE_ENV=production");
  const smtpUrl = env.SMTP_URL?.trim() ?? "";
  if (!smtpUrl && !devLogCodes) problems.push("SMTP_URL is not set (for example smtps://user:password@smtp.example.com:465)");
  const mailFrom = env.MAIL_FROM?.trim() || "";
  if (smtpUrl && !mailFrom) problems.push("MAIL_FROM is not set (for example \"EngiLoop <no-reply@example.com>\")");

  let serviceAccount: ServiceAccount | null = null;
  const saFile = env.GOOGLE_SERVICE_ACCOUNT_FILE?.trim();
  const saJson = env.GOOGLE_SERVICE_ACCOUNT_JSON?.trim();
  try {
    if (saFile) serviceAccount = JSON.parse(readFileSync(saFile, "utf8"));
    else if (saJson) serviceAccount = JSON.parse(saJson);
  } catch (e) {
    problems.push(`Could not read the Google service account: ${e instanceof Error ? e.message : e}`);
  }

  const rtdnSecret = env.RTDN_SECRET?.trim() ?? "";
  if (rtdnSecret && rtdnSecret.length < 24) problems.push("RTDN_SECRET must be at least 24 characters (use: openssl rand -hex 24)");

  const port = Number(env.PORT ?? 8080);
  if (!Number.isInteger(port) || port < 1 || port > 65535) problems.push("PORT is not a valid port");

  const config: Config = {
    host: env.HOST?.trim() || "127.0.0.1",
    port,
    databaseUrl: need("DATABASE_URL"),
    jwtSecret,
    packageName: env.ANDROID_PACKAGE_NAME?.trim() || "ai.engiloop.app",
    rtdnSecret,
    serviceAccount,
    smtpUrl,
    mailFrom,
    devLogCodes,
    trustProxy: env.TRUST_PROXY === "true",
  };
  if (problems.length) throw new Error("Configuration problems:\n- " + problems.join("\n- "));
  return config;
}
