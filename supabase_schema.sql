-- OZARA+ Supabase PostgreSQL Schema
-- Run this SQL once in your Supabase Dashboard -> SQL Editor.
-- Configure SUPABASE_URL and SUPABASE_ANON_KEY in AI Studio Secrets (never hardcode in app code).

create table if not exists public.ozara_users (
    uid text primary key,
    username text not null default '',
    display_name text not null default '',
    email text not null default '',
    ozara_number text not null default '',
    country_code text not null default 'UG',
    is_verified boolean not null default false,
    is_suspended boolean not null default false,
    is_banned boolean not null default false,
    suspended_reason text not null default '',
    app_version text not null default '',
    updated_at timestamptz not null default now()
);

create table if not exists public.ozara_channels (
    chat_id text primary key,
    title text not null,
    chat_type text not null default 'CHANNEL',
    description text not null default '',
    member_count integer not null default 1,
    is_public boolean not null default true,
    is_verified boolean not null default false,
    is_suspended boolean not null default false,
    is_blocked boolean not null default false,
    updated_at timestamptz not null default now()
);

create table if not exists public.ozara_tv_channels (
    id text primary key,
    name text not null,
    stream_uri text not null,
    category text not null default 'UGANDA',
    country text not null default 'Uganda',
    logo_url text not null default '',
    enabled boolean not null default true,
    updated_at timestamptz not null default now()
);

create table if not exists public.ozara_blocked_links (
    id text primary key,
    pattern text not null,
    host text not null default '',
    status text not null check (status in ('BLOCKED', 'SUSPENDED', 'ALLOWED')),
    reason text not null default '',
    hit_count integer not null default 0,
    updated_at timestamptz not null default now()
);

create table if not exists public.ozara_link_events (
    id text primary key,
    url text not null,
    host text not null default '',
    action text not null,
    source text not null default 'CHAT',
    reporter_uid text not null default '',
    created_at timestamptz not null default now()
);

create table if not exists public.ozara_announcements (
    id text primary key,
    title text not null,
    body text not null,
    target_country text not null default 'ALL',
    author_uid text not null default '',
    created_at timestamptz not null default now()
);

create table if not exists public.ozara_admin_audit_logs (
    id text primary key,
    action text not null,
    target_type text not null default '',
    target_id text not null default '',
    details text not null default '',
    admin_email text not null default '',
    created_at timestamptz not null default now()
);

-- Enable Row Level Security (RLS) on all tables
alter table public.ozara_users enable row level security;
alter table public.ozara_channels enable row level security;
alter table public.ozara_tv_channels enable row level security;
alter table public.ozara_blocked_links enable row level security;
alter table public.ozara_link_events enable row level security;
alter table public.ozara_announcements enable row level security;
alter table public.ozara_admin_audit_logs enable row level security;

-- Public read policies for non-sensitive catalog/rules tables
drop policy if exists "read_tv_channels" on public.ozara_tv_channels;
create policy "read_tv_channels" on public.ozara_tv_channels for select using (true);

drop policy if exists "read_blocked_links" on public.ozara_blocked_links;
create policy "read_blocked_links" on public.ozara_blocked_links for select using (true);

drop policy if exists "read_announcements" on public.ozara_announcements;
create policy "read_announcements" on public.ozara_announcements for select using (true);

drop policy if exists "read_public_channels" on public.ozara_channels;
create policy "read_public_channels" on public.ozara_channels for select using (is_public = true);

-- Note: For production multi-user writes, configure Supabase Auth JWT matching your boss admin email
-- ('davisikoba3@gmail.com') or route admin writes through a Supabase Edge Function with service_role key.
