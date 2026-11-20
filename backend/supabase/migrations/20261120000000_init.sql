-- EngiLoop backend schema (spec 21): accounts, purchases, entitlements, app config.
-- No project source code is ever stored here.

create table public.entitlements (
  user_id        uuid primary key references auth.users (id) on delete cascade,
  tier           text not null default 'FREE' check (tier in ('FREE', 'PRO', 'ULTRA')),
  product_id     text,
  state          text,
  expires_at     timestamptz,
  auto_renewing  boolean not null default false,
  purchase_token text,
  updated_at     timestamptz not null default now()
);

-- One row per Play purchase token, so a token can only ever unlock one account.
create table public.purchases (
  purchase_token         text primary key,
  user_id                uuid not null references auth.users (id) on delete cascade,
  product_id             text not null,
  linked_purchase_token  text,
  created_at             timestamptz not null default now(),
  updated_at             timestamptz not null default now()
);
create index purchases_user_idx on public.purchases (user_id);

create table public.app_config (
  key    text primary key,
  value  jsonb not null
);

alter table public.entitlements enable row level security;
alter table public.purchases    enable row level security;
alter table public.app_config   enable row level security;

-- Users can read only their own entitlement. Writes happen in Edge Functions with the service role.
create policy "read own entitlement" on public.entitlements
  for select to authenticated using (auth.uid() = user_id);

-- Purchases are never readable from the app.

-- App configuration is public, read-only.
create policy "read app config" on public.app_config
  for select to anon, authenticated using (true);

insert into public.app_config (key, value) values
  ('min_version_code', '1'::jsonb),
  ('notice', 'null'::jsonb);
