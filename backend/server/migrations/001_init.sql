-- EngiLoop backend schema: accounts, sign-in codes, sessions, purchases, entitlements, app config.
-- No project source code or AI traffic is ever stored here. Needs PostgreSQL 13+ (gen_random_uuid).

create table users (
  id          uuid primary key default gen_random_uuid(),
  email       text not null unique,
  created_at  timestamptz not null default now()
);

-- One pending 6-digit code per email. Only an HMAC of the code is stored.
create table otp_codes (
  email              text primary key,
  code_hash          text not null,
  expires_at         timestamptz not null,
  attempts           integer not null default 0,
  last_sent_at       timestamptz not null,
  window_started_at  timestamptz not null,
  sends_in_window    integer not null default 1
);

-- Refresh tokens (SHA-256 hashes only). Each refresh rotates the token.
create table sessions (
  token_hash  text primary key,
  user_id     uuid not null references users (id) on delete cascade,
  created_at  timestamptz not null default now(),
  expires_at  timestamptz not null
);
create index sessions_user_idx on sessions (user_id);

create table entitlements (
  user_id        uuid primary key references users (id) on delete cascade,
  tier           text not null default 'FREE' check (tier in ('FREE', 'PRO', 'ULTRA')),
  product_id     text,
  state          text,
  expires_at     timestamptz,
  auto_renewing  boolean not null default false,
  purchase_token text,
  updated_at     timestamptz not null default now()
);

-- One row per Play purchase token, so a token can only ever unlock one account.
create table purchases (
  purchase_token  text primary key,
  user_id         uuid not null references users (id) on delete cascade,
  product_id      text not null,
  created_at      timestamptz not null default now()
);
create index purchases_user_idx on purchases (user_id);

-- Public, read-only settings for the app (served at GET /v1/config).
create table app_config (
  key    text primary key,
  value  jsonb not null
);

insert into app_config (key, value) values
  ('min_version_code', '1'::jsonb),
  ('notice', 'null'::jsonb);
