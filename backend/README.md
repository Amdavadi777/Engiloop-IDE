# EngiLoop backend (self-hosted)

The backend is a small server that runs on your own VPS. It handles only four things:

- accounts, with sign-in by a 6-digit email code;
- checking Google Play subscriptions;
- plans (entitlements);
- account deletion.

Coding requests, prompts and project source code never pass through it. The AI engine runs on the phone.

```
backend/server/
  src/              The API (Node.js 22.18+, TypeScript run directly, no build step)
  migrations/       PostgreSQL schema, applied automatically at start
  public/           Web page for account deletion (Google Play requires one), and an optional privacy.html
  test/             API tests (in-memory and real PostgreSQL)
  Dockerfile, docker-compose.yml, Caddyfile, .env.example
  deploy/           systemd unit, host Caddyfile and backup script, for running without Docker
```

The only dependencies are `pg` (PostgreSQL) and `nodemailer` (SMTP). Caddy sits in front and gets the HTTPS certificate from Let's Encrypt by itself.

## What you need

- **A VPS** running Ubuntu 22.04 or 24.04 (Debian works too). 1 vCPU and 1 GB of RAM is plenty.
- **A domain or subdomain** for the API, such as `api.your-domain.com`. Add a DNS **A** record pointing at the VPS IP, and an **AAAA** record if the VPS has IPv6.
- **An SMTP account** for sending the sign-in codes. Your own mail server works, and so does any provider: Zoho, Brevo, Amazon SES, Mailgun, or Gmail/Google Workspace with an app password. Set up SPF and DKIM for the sending domain, or the codes will land in spam.
- **Google Play Console access**, for the products, service account and notifications in step 6.

## Option A: Docker Compose (recommended)

### 1. Prepare the server

```sh
# as root or with sudo
apt update && apt -y upgrade
curl -fsSL https://get.docker.com | sh          # Docker Engine + Compose plugin
ufw allow OpenSSH && ufw allow 80/tcp && ufw allow 443/tcp && ufw allow 443/udp && ufw --force enable
```

### 2. Get the code

```sh
mkdir -p /opt/engiloop && cd /opt/engiloop
git clone https://github.com/Amdavadi777/Engiloop-IDE.git .
cd backend/server
```

### 3. Configure

```sh
cp .env.example .env
nano .env
```

Fill in these values:

| Setting | Value |
|---|---|
| `DOMAIN` | Your API hostname, such as `api.your-domain.com` |
| `POSTGRES_PASSWORD` | Output of `openssl rand -hex 24` |
| `JWT_SECRET` | Output of `openssl rand -hex 32` |
| `SMTP_URL` | For example `smtps://user:password@smtp.zoho.in:465`. URL-encode special characters in the password (`@` becomes `%40`). |
| `MAIL_FROM` | For example `"EngiLoop <no-reply@your-domain.com>"` |
| `RTDN_SECRET` | Output of `openssl rand -hex 24` |
| `ANDROID_PACKAGE_NAME` | `ai.engiloop.app`, unless you change the app id |

Put the Google service account key (step 6) at `secrets/service-account.json`:

```sh
mkdir -p secrets && chmod 700 secrets
# copy the downloaded JSON key here, then:
chmod 600 secrets/service-account.json
```

The server starts without the key. Sign-in works, but buying a plan shows "The server can't check purchases yet" until you add it.

### 4. Start

```sh
docker compose up -d --build
docker compose ps
docker compose logs -f api        # "EngiLoop backend listening", "SMTP connection OK"
curl https://api.your-domain.com/health      # {"ok":true}
```

This starts three containers:
- `db`: PostgreSQL 16. Its data lives in a Docker volume and is not exposed to the internet.
- `api`: the server.
- `caddy`: serves HTTPS on ports 80 and 443 and renews the certificate automatically.

### 5. Updates and backups

```sh
# Update to the latest code (migrations run automatically)
cd /opt/engiloop && git pull && cd backend/server && docker compose up -d --build

# Daily backup at 03:15, kept 14 days, in /var/backups/engiloop
( crontab -l 2>/dev/null; echo "15 3 * * * /opt/engiloop/backend/server/deploy/backup.sh docker >> /var/log/engiloop-backup.log 2>&1" ) | crontab -

# Restore a backup
gunzip -c /var/backups/engiloop/engiloop-YYYYMMDD-HHMMSS.sql.gz | docker compose exec -T db psql -U engiloop -d engiloop
```

Copy the backups off the VPS as well, for example with your provider's snapshots or `rclone`.

## Option B: without Docker (systemd)

```sh
# Node.js 22, PostgreSQL and Caddy
curl -fsSL https://deb.nodesource.com/setup_22.x | bash - && apt install -y nodejs
apt install -y postgresql
apt install -y debian-keyring debian-archive-keyring apt-transport-https curl
curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/gpg.key' | gpg --dearmor -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt' > /etc/apt/sources.list.d/caddy-stable.list
apt update && apt install -y caddy

# Database
PASS=$(openssl rand -hex 24); echo "DB password: $PASS"
sudo -u postgres psql -c "create user engiloop with password '$PASS';" -c "create database engiloop owner engiloop;"

# Code and a service user
useradd --system --home /opt/engiloop --shell /usr/sbin/nologin engiloop
mkdir -p /opt/engiloop && git clone https://github.com/Amdavadi777/Engiloop-IDE.git /opt/engiloop
cd /opt/engiloop/backend/server && npm ci --omit=dev

# Settings: same keys as .env.example, plus DATABASE_URL
mkdir -p /etc/engiloop && cp .env.example /etc/engiloop/backend.env
nano /etc/engiloop/backend.env
#   DATABASE_URL=postgres://engiloop:<PASS>@127.0.0.1:5432/engiloop
#   GOOGLE_SERVICE_ACCOUNT_FILE=/etc/engiloop/service-account.json
chown -R root:engiloop /etc/engiloop && chmod 750 /etc/engiloop && chmod 640 /etc/engiloop/*

# Service and HTTPS
cp deploy/engiloop-backend.service /etc/systemd/system/
systemctl daemon-reload && systemctl enable --now engiloop-backend
cp deploy/Caddyfile /etc/caddy/Caddyfile && nano /etc/caddy/Caddyfile   # set your domain
systemctl reload caddy
journalctl -u engiloop-backend -f
```

Backups: `deploy/backup.sh host`, using the same cron line as option A but with `host` instead of `docker`.

## Option C: MySQL or MariaDB (cPanel, aaPanel, phpMyAdmin hosting)

The server also works with MySQL 8 or MariaDB 10.6 and later instead of PostgreSQL. It picks the database from the URL.

1. Create a database and a user in your panel, for example `engiloop`.
2. Set the URL in `.env` (or `/etc/engiloop/backend.env`):
   ```
   DATABASE_URL=mysql://engiloop_user:PASSWORD@127.0.0.1:3306/engiloop
   ```
   URL-encode special characters in the password (`@` becomes `%40`).
3. Start the server as in option B (`npm ci --omit=dev`, then the systemd unit, or your panel's Node.js app manager with `node src/main.ts`). It creates the tables at start. You can also import `server/engiloop_mysql.sql` in phpMyAdmin first.

Times are stored in UTC, so it doesn't matter which time zone the MySQL server uses. Back up the database with your panel's backup tool or `mysqldump`.

## 6. Google Play setup (you)

None of this can be done from the code. Each step needs your accounts.

1. **Products.** In Play Console → Monetize → Subscriptions, create `engiloop_pro` and `engiloop_ultra`. Give each one two base plans, `monthly` and `yearly`, and set the prices there (for example ₹199 and ₹399 a month). The app shows the prices Google returns.
2. **Service account.**
   - In Google Cloud, enable the **Google Play Android Developer API** and create a service account.
   - Create a JSON key for it.
   - In Play Console → Users and permissions, invite the service account's email with "View financial data" and "Manage orders and subscriptions".
   - Put the key on the server, as in step 3.
   - Restart with `docker compose restart api`.
3. **Real-time developer notifications.**
   - In Google Cloud Pub/Sub, create a topic such as `engiloop-play`.
   - Grant `google-play-developer-notifications@system.gserviceaccount.com` the **Pub/Sub Publisher** role on the topic.
   - In Play Console → Monetization setup, enter the topic name and send a test notification.
   - Create a **push** subscription on the topic with this endpoint:
     `https://api.your-domain.com/v1/play/rtdn?secret=<RTDN_SECRET>`

## 7. Point the app at your server

Put this in `local.properties` in the app project. That file is never committed.

```
engiloop.backendUrl=https://api.your-domain.com
```

The URL must use `https://`. A build without it runs on the Free plan and says "Accounts and subscriptions are not set up in this build".

## 8. Web pages Google Play asks for

- **Account deletion:** `https://api.your-domain.com/delete-account`. The user enters their email, gets a code, and deletes the account. Use this URL in the Data safety form.
- **Privacy policy:** fill in `docs/release/PRIVACY_POLICY.md`, save it as HTML at `backend/server/public/privacy.html`, and redeploy. It is then served at `https://api.your-domain.com/privacy`.

## API

All responses are JSON. Errors look like `{"error": "<code>"}`.

| Method and path | Auth | What it does |
|---|---|---|
| `GET /health` | none | Liveness check |
| `GET /v1/config` | none | Public app settings (`app_config` table): `min_version_code`, `notice` |
| `POST /v1/auth/code` `{email}` | none | Emails a 6-digit code (valid 10 minutes; at most 1 a minute and 5 an hour per email) |
| `POST /v1/auth/verify` `{email, code}` | none | Returns `{access_token, refresh_token, expires_at, expires_in, user}`. The account is created on first sign-in. 5 wrong tries end the code. |
| `POST /v1/auth/refresh` `{refresh_token}` | none | New access token. The refresh token rotates, and the old one stops working. |
| `POST /v1/auth/logout` `{refresh_token}` | none | Ends that session |
| `GET /v1/entitlement` | Bearer | The caller's plan |
| `POST /v1/purchases/verify` `{product_id, purchase_token, package_name}` | Bearer | Checks the purchase with Google, binds the token to this account, acknowledges it, and returns the plan |
| `DELETE /v1/account` | Bearer | Deletes the account, its sessions, purchases and plan |
| `POST /v1/play/rtdn?secret=…` | secret | Google Play notifications. Re-reads the subscription from Google rather than trusting the message. |

To change what the app shows (minimum version, a notice), run this for Docker:
`docker compose exec db psql -U engiloop -c "update app_config set value='\"Maintenance tonight\"' where key='notice';"`

## Security notes

- **Sign-in codes and refresh tokens** are stored only as hashes. Access tokens are HS256 JWTs that last one hour, signed with `JWT_SECRET`. Changing `JWT_SECRET` signs everyone out.
- **Rate limits:**
  - per email: 1 code a minute and 5 an hour, with 5 tries per code;
  - per IP: 30 sign-in calls every 10 minutes.
  The IP comes from Caddy's `X-Forwarded-For`, and only when `TRUST_PROXY=true`.
- **Network exposure.** The database is never exposed. The API listens only inside Docker (or on 127.0.0.1 with systemd), and only Caddy is public.
- **Logs** show the method, path, status and time, but never bodies, tokens or the RTDN secret.
- **Purchases.** A plan is granted only after Google confirms the purchase. Each purchase token can unlock only one account.

## Tests

```sh
cd backend/server
npm ci
npm test                    # 26 tests, using the in-memory store
npm run typecheck
TEST_DATABASE_URL=postgres://user:pass@127.0.0.1:5432/throwaway npm test   # also runs every API test on PostgreSQL (wipes that database)
TEST_MYSQL_URL=mysql://root:pass@127.0.0.1:3306/throwaway npm test          # same on MySQL / MariaDB
```

**Verified:**
- All 42 tests pass, including the run against PostgreSQL 16.
- The Docker Compose stack started with PostgreSQL, the API and Caddy (HTTPS on `localhost`). Sign-in, the plan lookup, the deletion page and account deletion worked through Caddy. Migrations ran once and were skipped on restart.

**Not yet tested** against the live Google Play API or a real SMTP server. Those need your accounts.
