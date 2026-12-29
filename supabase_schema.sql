-- =============================================================================
-- OZARA+ Complete Supabase PostgreSQL Schema, RLS Policies, Indexes & Realtime
-- Run this entire script once in: Supabase Dashboard -> SQL Editor
-- Covers every feature in OZARA+:
--   1. Auth Profiles, Directory, Virtual OZARA+ Numbers & FCM Device Tokens
--   2. Direct Chats, Groups, Channels, Communities, Secret Chats & Cinema Mode
--   3. Messages (Text, Media, Voice, Poll, Animated Emoji, View-Once, Receipts)
--   4. Moderated Pending Posts, Chat Requests & Global Community Chat
--   5. 24-Hour Statuses (Text, Image, Video, Music Snippets, Viewers, Likes)
--   6. WebRTC Voice/Video Call Signaling, Trickle ICE Candidates & Call Logs
--   7. Live TV Catalog, Watch Together Live Rooms/Chat & OBPay VIP TV Passes
--   8. Custom Sticker Packs, Cinema Applications/Movies/Reports, Shop & Ads
--   9. Trending Videos, App Config, Country Control, Updates, Link Safety & Audit Logs
--  10. Supabase Realtime Publication & Storage Bucket Policies
-- =============================================================================

create extension if not exists pgcrypto;

-- -----------------------------------------------------------------------------
-- Helper functions for Auth & Row Level Security (avoiding RLS recursion)
-- Supports Supabase Auth UUIDs and Firebase/custom JWT sub claims.
-- -----------------------------------------------------------------------------
create or replace function public.current_uid()
returns text
language sql
stable
as $$
  select coalesce(auth.jwt() ->> 'sub', auth.uid()::text, '');
$$;

create or replace function public.is_signed_in()
returns boolean
language sql
stable
as $$
  select auth.role() = 'authenticated' and public.current_uid() <> '';
$$;

create or replace function public.is_boss_admin()
returns boolean
language sql
stable
as $$
  select
    public.is_signed_in()
    and lower(coalesce(auth.jwt() ->> 'email', '')) = 'davisikoba3@gmail.com'
    and coalesce((auth.jwt() ->> 'email_verified')::boolean, false) = true;
$$;

create or replace function public.touch_updated_at()
returns trigger
language plpgsql
as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

-- =============================================================================
-- 1. USERS, PUBLIC DIRECTORY, VIRTUAL NUMBERS & FCM TOKENS
-- =============================================================================

create table if not exists public.ozara_users (
  uid text primary key,
  user_id text not null default '',
  username text not null default '',
  display_name text not null default '',
  email text not null default '',
  avatar_url text not null default '',
  bio text not null default 'Hey, I''m on OZARA+',
  phone_number text not null default '',
  phone_verified boolean not null default false,
  ozara_number text not null default '',
  ozara_number_raw text not null default '',
  ozara_dial_code text not null default '+256',
  country text not null default 'Uganda',
  country_code text not null default 'UG',
  language text not null default 'en',
  number_find_privacy text not null default 'EVERYONE'
    check (number_find_privacy in ('EVERYONE', 'CONTACTS', 'NOBODY')),
  show_number_in_groups boolean not null default true,
  show_online_status boolean not null default true,
  read_receipts boolean not null default true,
  vps_sync_enabled boolean not null default true,
  two_step_enabled boolean not null default false,
  fingerprint_lock_enabled boolean not null default false,
  font_size_mode text not null default 'MEDIUM'
    check (font_size_mode in ('SMALL', 'MEDIUM', 'LARGE')),
  username_edited_once boolean not null default false,
  is_profile_complete boolean not null default false,
  is_online boolean not null default false,
  is_verified boolean not null default false,
  has_blue_tick boolean not null default false,
  is_suspended boolean not null default false,
  suspended_reason text not null default '',
  is_banned boolean not null default false,
  banned_reason text not null default '',
  is_admin boolean not null default false,
  role text not null default 'USER',
  app_version text not null default '',
  version_code integer not null default 0,
  posts_count integer not null default 0,
  followers_count integer not null default 0,
  following_count integer not null default 0,
  fcm_tokens text[] not null default '{}',
  last_seen timestamptz not null default now(),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_users_username on public.ozara_users (lower(username));
create index if not exists idx_ozara_users_country on public.ozara_users (country_code);

create table if not exists public.ozara_directory (
  uid text primary key references public.ozara_users(uid) on delete cascade,
  user_id text not null default '',
  username text not null,
  display_name text not null,
  avatar_url text not null default '',
  avatar_data text not null default '',
  banner_data text not null default '',
  bio text not null default 'Hey, I''m on OZARA+',
  ozara_number text not null default '',
  ozara_number_formatted text not null default '',
  ozara_country_code text not null default '+256',
  country text not null default 'Uganda',
  country_code text not null default 'UG',
  number_find_privacy text not null default 'EVERYONE'
    check (number_find_privacy in ('EVERYONE', 'CONTACTS', 'NOBODY')),
  show_number_in_groups boolean not null default true,
  phone_hash text not null default '',
  phone_verified boolean not null default true,
  public_key_b64 text not null default '',
  key_fingerprint text not null default '',
  is_online boolean not null default false,
  last_seen_text text not null default '',
  verified_black_star boolean not null default false,
  account_status text not null default 'ACTIVE'
    check (account_status in ('ACTIVE', 'SUSPENDED', 'BANNED')),
  last_seen timestamptz not null default now(),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create unique index if not exists idx_ozara_directory_username_unique
  on public.ozara_directory (lower(username));
create index if not exists idx_ozara_directory_ozara_number
  on public.ozara_directory (ozara_number);

create table if not exists public.ozara_numbers (
  ozara_number text primary key,
  uid text not null references public.ozara_users(uid) on delete cascade,
  country_code text not null,
  created_at timestamptz not null default now()
);

create index if not exists idx_ozara_numbers_uid on public.ozara_numbers (uid);

create table if not exists public.ozara_fcm_devices (
  uid text primary key references public.ozara_users(uid) on delete cascade,
  fcm_token text not null default '',
  country_code text not null default 'UG',
  topics text[] not null default '{}',
  platform text not null default 'android',
  app_version text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- =============================================================================
-- 2. CHATS, GROUPS, CHANNELS, COMMUNITIES, SECRET CHATS & MESSAGES
-- =============================================================================

create table if not exists public.ozara_channels (
  chat_id text primary key,
  title text not null,
  chat_type text not null default 'CHANNEL',
  kind text not null default 'CHANNEL',
  description text not null default '',
  owner_id text not null default '',
  created_by text not null default '',
  member_uids text[] not null default '{}',
  admin_uids text[] not null default '{}',
  pending_member_uids text[] not null default '{}',
  member_profiles jsonb not null default '{}'::jsonb,
  member_count integer not null default 1,
  is_public boolean not null default true,
  is_verified boolean not null default false,
  is_suspended boolean not null default false,
  is_blocked boolean not null default false,
  suspended_reason text not null default '',
  who_can_send text not null default 'EVERYONE',
  who_can_edit text not null default 'ADMINS',
  who_can_add text not null default 'ADMINS',
  approve_new_members boolean not null default false,
  approve_posts boolean not null default false,
  allow_view_once boolean not null default true,
  disappearing_sec integer not null default 0,
  slow_mode_sec integer not null default 0,
  invite_code text not null default '',
  group_color text not null default '',
  avatar_data text not null default '',
  banner_data text not null default '',
  group_whatsapp text not null default '',
  group_location text not null default '',
  typing_uids text[] not null default '{}',
  pinned_message_id text not null default '',
  pinned_message_text text not null default '',
  pinned_message_preview text not null default '',
  pinned_by_name text not null default '',
  last_message_preview text not null default '',
  last_sender_id text not null default '',
  -- Group Cinema fields
  cinema_approved boolean not null default false,
  cinema_suspended boolean not null default false,
  cinema_owner_id text not null default '',
  cinema_name text not null default '',
  cinema_welcome_message text not null default '',
  mtn_merchant_code text not null default '',
  airtel_merchant_code text not null default '',
  merchant_name text not null default '',
  single_movie_price_ugx integer not null default 0,
  plan_prices_ugx jsonb not null default '{}'::jsonb,
  plan_enabled jsonb not null default '{}'::jsonb,
  board_names jsonb not null default '[]'::jsonb,
  cinema_layout text not null default 'GRID',
  featured_movie_id text not null default '',
  show_movie_price boolean not null default true,
  show_movie_rating boolean not null default true,
  show_movie_views boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_channels_members_gin
  on public.ozara_channels using gin (member_uids);
create index if not exists idx_ozara_channels_public
  on public.ozara_channels (is_public, updated_at desc);

create table if not exists public.ozara_chat_user_state (
  chat_id text not null references public.ozara_channels(chat_id) on delete cascade,
  uid text not null references public.ozara_users(uid) on delete cascade,
  unread_count integer not null default 0,
  is_archived boolean not null default false,
  is_pinned boolean not null default false,
  is_muted boolean not null default false,
  is_saved_messages boolean not null default false,
  draft_text text not null default '',
  updated_at timestamptz not null default now(),
  primary key (chat_id, uid)
);

create table if not exists public.ozara_messages (
  id text primary key,
  chat_id text not null references public.ozara_channels(chat_id) on delete cascade,
  sender_id text not null,
  sender_name text not null default 'Member',
  member_uids text[] not null default '{}',
  message_type text not null default 'TEXT',
  text text not null default '',
  ciphertext_b64 text not null default '',
  iv_b64 text not null default '',
  encryption_scheme text not null default 'PLAIN',
  media_url text not null default '',
  extra_json text not null default '',
  reply_to_id text not null default '',
  reply_to_sender text not null default '',
  reply_to_preview text not null default '',
  is_forwarded boolean not null default false,
  is_edited boolean not null default false,
  is_deleted boolean not null default false,
  edited_at timestamptz,
  view_once_opened_by text[] not null default '{}',
  media_cleared boolean not null default false,
  screenshot_alert_by text[] not null default '{}',
  reaction_emoji text not null default '',
  reaction_count integer not null default 0,
  reactions jsonb not null default '{}'::jsonb,
  poll_votes jsonb not null default '{}'::jsonb,
  view_count integer not null default 1,
  delivery_state text not null default 'SENT_SINGLE'
    check (delivery_state in ('SENDING', 'SENT_SINGLE', 'DELIVERED', 'READ', 'FAILED')),
  received_by_uids text[] not null default '{}',
  read_by_uids text[] not null default '{}',
  disappear_at_ms bigint not null default 0,
  created_at_ms bigint not null default ((extract(epoch from now()) * 1000)::bigint),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_messages_chat_time
  on public.ozara_messages (chat_id, created_at_ms desc);
create index if not exists idx_ozara_messages_members_gin
  on public.ozara_messages using gin (member_uids);

create table if not exists public.ozara_chat_pending_posts (
  id text primary key,
  chat_id text not null references public.ozara_channels(chat_id) on delete cascade,
  author_id text not null,
  author_name text not null default 'Member',
  message_type text not null default 'TEXT',
  text text not null default '',
  media_url text not null default '',
  status text not null default 'PENDING'
    check (status in ('PENDING', 'APPROVED', 'REJECTED')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_pending_posts_chat
  on public.ozara_chat_pending_posts (chat_id, status);

create table if not exists public.ozara_chat_requests (
  id text primary key,
  from_uid text not null,
  to_uid text not null,
  participant_uids text[] not null default '{}',
  status text not null default 'PENDING'
    check (status in ('PENDING', 'APPROVED', 'DECLINED')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_chat_requests_participants_gin
  on public.ozara_chat_requests using gin (participant_uids);

create table if not exists public.ozara_universal_messages (
  id text primary key,
  sender_id text not null,
  sender_name text not null,
  message_type text not null default 'TEXT',
  text text not null default '',
  media_url text not null default '',
  active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_universal_active_time
  on public.ozara_universal_messages (active, created_at desc);

-- =============================================================================
-- 3. 24-HOUR STATUS UPDATES (TEXT, PHOTO, VIDEO, MUSIC, PRIVACY, VIEWS/LIKES)
-- =============================================================================

create table if not exists public.ozara_statuses (
  id text primary key,
  user_id text not null,
  username text not null default 'Member',
  user_avatar_url text not null default '',
  is_verified boolean not null default false,
  caption text not null default '',
  media_type text not null default 'TEXT'
    check (media_type in ('TEXT', 'IMAGE', 'VIDEO')),
  media_url text not null default '',
  bg_color_hex text not null default '#1565C0',
  filter_mode text not null default 'NORMAL',
  overlay_text text not null default '',
  overlay_color_hex text not null default '#FFFFFF',
  feeling text not null default '',
  privacy_mode text not null default 'MY_CONTACTS'
    check (privacy_mode in ('MY_CONTACTS', 'EXCEPT', 'ONLY_SHARE')),
  allowed_uids text[] not null default '{}',
  excluded_uids text[] not null default '{}',
  song_title text not null default '',
  song_artist text not null default '',
  song_track_id text not null default '',
  song_preview_url text not null default '',
  song_artwork_url text not null default '',
  song_start_ms bigint not null default 0,
  music_volume integer not null default 80,
  video_volume integer not null default 100,
  trim_start_ms bigint not null default 0,
  trim_end_ms bigint not null default 60000,
  is_muted_video boolean not null default false,
  viewer_uids text[] not null default '{}',
  viewer_times jsonb not null default '{}'::jsonb,
  liked_by_uids text[] not null default '{}',
  like_count integer not null default 0,
  active boolean not null default true,
  expires_at timestamptz not null default (now() + interval '24 hours'),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_statuses_active_expires
  on public.ozara_statuses (active, expires_at desc);

-- =============================================================================
-- 4. WEBRTC VOICE/VIDEO CALLS, TRICKLE ICE CANDIDATES & CALL HISTORY LOGS
-- =============================================================================

create table if not exists public.ozara_calls (
  id text primary key,
  caller_id text not null,
  caller_name text not null default 'OZARA+ Caller',
  receiver_id text not null,
  receiver_name text not null default 'Member',
  call_type text not null default 'VOICE'
    check (call_type in ('VOICE', 'VIDEO')),
  status text not null default 'RINGING'
    check (status in ('RINGING', 'ANSWERED', 'CONNECTED', 'DECLINED', 'ENDED', 'MISSED', 'BUSY')),
  offer_sdp text not null default '',
  answer_sdp text not null default '',
  ended_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_calls_receiver_status
  on public.ozara_calls (receiver_id, status, created_at desc);

create table if not exists public.ozara_call_candidates (
  id text primary key default gen_random_uuid()::text,
  call_id text not null references public.ozara_calls(id) on delete cascade,
  sender_id text not null,
  sdp_mid text not null default '',
  sdp_m_line_index integer not null default 0,
  candidate text not null,
  created_at timestamptz not null default now()
);

create index if not exists idx_ozara_call_candidates_call
  on public.ozara_call_candidates (call_id, created_at asc);

create table if not exists public.ozara_call_logs (
  id text primary key,
  owner_uid text not null,
  peer_uid text not null,
  peer_name text not null default '',
  peer_avatar_url text not null default '',
  call_type text not null default 'VOICE'
    check (call_type in ('VOICE', 'VIDEO')),
  direction text not null default 'OUTGOING'
    check (direction in ('OUTGOING', 'INCOMING', 'MISSED')),
  duration_sec integer not null default 0,
  timestamp_ms bigint not null default ((extract(epoch from now()) * 1000)::bigint),
  created_at timestamptz not null default now()
);

create index if not exists idx_ozara_call_logs_owner_time
  on public.ozara_call_logs (owner_uid, timestamp_ms desc);

-- =============================================================================
-- 5. LIVE TV CATALOG, WATCH TOGETHER ROOMS & OBPAY VIP PASSES
-- =============================================================================

create table if not exists public.ozara_tv_channels (
  id text primary key,
  name text not null,
  stream_uri text not null,
  embed_url text not null default '',
  category text not null default 'UGANDA',
  country text not null default 'Uganda',
  description text not null default '',
  logo_url text not null default '',
  referer text not null default '',
  payment_link text not null default '',
  is_radio_audio_only boolean not null default false,
  is_live boolean not null default true,
  epg_now text not null default 'Live Broadcast',
  epg_next text not null default 'Next Program • Upcoming',
  is_vip boolean not null default false,
  enabled boolean not null default true,
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_watch_together_rooms (
  id text primary key,
  room_code text not null,
  channel_id text not null,
  channel_name text not null default 'Live Stream',
  host_id text not null,
  host_name text not null default 'Host',
  participant_uids text[] not null default '{}',
  active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_watch_rooms_active
  on public.ozara_watch_together_rooms (active, updated_at desc);

create table if not exists public.ozara_watch_together_messages (
  id text primary key,
  room_id text not null references public.ozara_watch_together_rooms(id) on delete cascade,
  sender_id text not null,
  sender_name text not null,
  text text not null default '',
  reaction text not null default '',
  created_at timestamptz not null default now()
);

create index if not exists idx_ozara_watch_msgs_room_time
  on public.ozara_watch_together_messages (room_id, created_at asc);

create table if not exists public.ozara_tv_vip_passes (
  id text primary key,
  uid text not null references public.ozara_users(uid) on delete cascade,
  tier text not null default 'VIP_TV_MONTHLY',
  status text not null default 'ACTIVE'
    check (status in ('PENDING', 'ACTIVE', 'EXPIRED', 'CANCELLED')),
  amount_ugx integer not null default 5000,
  payment_reference text not null default '',
  expires_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_ozara_vip_passes_uid on public.ozara_tv_vip_passes (uid, status);

-- =============================================================================
-- 6. STICKERS, CINEMA, SHOP, TRENDING VIDEOS & TOP BANNER ADS
-- =============================================================================

create table if not exists public.ozara_stickers (
  id text primary key,
  owner_uid text not null,
  pack_name text not null default 'My Stickers',
  image_url text not null,
  label text not null default 'Sticker',
  is_public boolean not null default false,
  created_at timestamptz not null default now()
);

create index if not exists idx_ozara_stickers_pack on public.ozara_stickers (pack_name);

create table if not exists public.ozara_cinema_applications (
  id text primary key,
  applicant_uid text not null,
  chat_id text not null default '',
  cinema_name text not null default '',
  mtn_merchant_code text not null default '',
  airtel_merchant_code text not null default '',
  status text not null default 'PENDING'
    check (status in ('PENDING', 'APPROVED', 'REJECTED')),
  notes text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_cinema_movies (
  id text primary key,
  chat_id text not null default '',
  uploader_id text not null,
  title text not null,
  description text not null default '',
  poster_url text not null default '',
  video_url text not null default '',
  price_ugx integer not null default 0,
  board_name text not null default 'Featured',
  rating numeric(3,1) not null default 5.0,
  views_count bigint not null default 0,
  active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_cinema_reports (
  id text primary key default gen_random_uuid()::text,
  reporter_id text not null,
  target_uid text not null default '',
  chat_id text not null default '',
  message_id text not null default '',
  movie_id text not null default '',
  reason text not null default '',
  status text not null default 'OPEN'
    check (status in ('OPEN', 'REVIEWING', 'RESOLVED', 'DISMISSED')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_trending_videos (
  id text primary key,
  uploader_uid text not null,
  youtube_video_id text not null,
  title text not null,
  category text not null default 'ALL',
  views_count bigint not null default 0,
  likes_count bigint not null default 0,
  comments_count bigint not null default 0,
  shares_count bigint not null default 0,
  liked_by_uids text[] not null default '{}',
  comments jsonb not null default '[]'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_shop_stores (
  id text primary key,
  owner_uid text not null,
  store_name text not null,
  description text not null default '',
  logo_url text not null default '',
  country_code text not null default 'UG',
  followers_uids text[] not null default '{}',
  is_verified boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_shop_products (
  id text primary key,
  store_id text references public.ozara_shop_stores(id) on delete cascade,
  seller_uid text not null,
  title text not null,
  description text not null default '',
  image_url text not null default '',
  price_ugx bigint not null default 0 check (price_ugx >= 0),
  category text not null default 'GENERAL',
  views_count bigint not null default 0,
  likes_count bigint not null default 0,
  liked_by_uids text[] not null default '{}',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_ads (
  id text primary key,
  enabled boolean not null default true,
  auto_play boolean not null default true,
  slide_duration integer not null default 5,
  show_to text not null default 'ALL',
  banners jsonb not null default '[]'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- =============================================================================
-- 7. REMOTE CONFIG, COUNTRY CONTROL, UPDATES, ANNOUNCEMENTS, LINKS & AUDIT
-- =============================================================================

create table if not exists public.ozara_app_config (
  doc_id text primary key,
  payload jsonb not null default '{}'::jsonb,
  updated_by text not null default '',
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_country_controls (
  country_code text primary key,
  mode text not null default 'ALLOW'
    check (mode in ('ALLOW', 'READ_ONLY', 'BLOCK')),
  cut_off_message text not null default '',
  updated_by text not null default '',
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_app_releases (
  id text primary key,
  version_name text not null,
  version_code integer not null default 1,
  whats_new text not null default '',
  download_url text not null default '',
  force_update boolean not null default false,
  active boolean not null default true,
  published_by text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_announcements (
  id text primary key,
  title text not null,
  body text not null,
  target_country text not null default 'ALL',
  fcm_topic text not null default 'announcements',
  priority text not null default 'INFO',
  author_uid text not null default '',
  active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_blocked_links (
  id text primary key,
  pattern text not null,
  host text not null default '',
  status text not null check (status in ('BLOCKED', 'SUSPENDED', 'ALLOWED')),
  reason text not null default '',
  hit_count integer not null default 0,
  updated_by text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ozara_link_events (
  id text primary key,
  url text not null,
  host text not null default '',
  rule_id text not null default '',
  action text not null check (action in ('BLOCKED', 'SUSPENDED', 'MONITORED')),
  source text not null default 'CHAT',
  reporter_uid text not null default '',
  created_at timestamptz not null default now()
);

create table if not exists public.ozara_admin_audit_logs (
  id text primary key,
  action text not null,
  target_type text not null default '',
  target_id text not null default '',
  details text not null default '',
  admin_email text not null default '',
  admin_uid text not null default '',
  created_at timestamptz not null default now()
);

create table if not exists public.ozara_global_stats (
  stat_id text primary key,
  total_users bigint not null default 0,
  active_chats bigint not null default 0,
  total_messages bigint not null default 0,
  total_calls bigint not null default 0,
  extra jsonb not null default '{}'::jsonb,
  updated_at timestamptz not null default now()
);

-- Membership helper functions (defined after ozara_channels exists)
create or replace function public.is_chat_member(target_chat_id text)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1
    from public.ozara_channels c
    where c.chat_id = target_chat_id
      and public.current_uid() = any(c.member_uids)
  );
$$;

create or replace function public.is_chat_admin(target_chat_id text)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1
    from public.ozara_channels c
    where c.chat_id = target_chat_id
      and (
        c.owner_id = public.current_uid()
        or c.created_by = public.current_uid()
        or public.current_uid() = any(c.admin_uids)
      )
  );
$$;

-- Updated-at triggers
do $$
declare
  tbl text;
begin
  foreach tbl in array array[
    'ozara_users', 'ozara_directory', 'ozara_fcm_devices', 'ozara_channels',
    'ozara_chat_user_state', 'ozara_messages', 'ozara_chat_pending_posts',
    'ozara_chat_requests', 'ozara_universal_messages', 'ozara_statuses',
    'ozara_calls', 'ozara_tv_channels', 'ozara_watch_together_rooms',
    'ozara_tv_vip_passes', 'ozara_cinema_applications', 'ozara_cinema_movies',
    'ozara_cinema_reports', 'ozara_trending_videos', 'ozara_shop_stores',
    'ozara_shop_products', 'ozara_ads', 'ozara_app_config',
    'ozara_country_controls', 'ozara_app_releases', 'ozara_announcements',
    'ozara_blocked_links', 'ozara_global_stats'
  ]
  loop
    execute format('drop trigger if exists trg_touch_%I on public.%I;', tbl, tbl);
    execute format(
      'create trigger trg_touch_%I before update on public.%I for each row execute function public.touch_updated_at();',
      tbl, tbl
    );
  end loop;
end $$;

-- =============================================================================
-- 8. ENABLE ROW LEVEL SECURITY ON EVERY TABLE
-- =============================================================================

alter table public.ozara_users enable row level security;
alter table public.ozara_directory enable row level security;
alter table public.ozara_numbers enable row level security;
alter table public.ozara_fcm_devices enable row level security;
alter table public.ozara_channels enable row level security;
alter table public.ozara_chat_user_state enable row level security;
alter table public.ozara_messages enable row level security;
alter table public.ozara_chat_pending_posts enable row level security;
alter table public.ozara_chat_requests enable row level security;
alter table public.ozara_universal_messages enable row level security;
alter table public.ozara_statuses enable row level security;
alter table public.ozara_calls enable row level security;
alter table public.ozara_call_candidates enable row level security;
alter table public.ozara_call_logs enable row level security;
alter table public.ozara_tv_channels enable row level security;
alter table public.ozara_watch_together_rooms enable row level security;
alter table public.ozara_watch_together_messages enable row level security;
alter table public.ozara_tv_vip_passes enable row level security;
alter table public.ozara_stickers enable row level security;
alter table public.ozara_cinema_applications enable row level security;
alter table public.ozara_cinema_movies enable row level security;
alter table public.ozara_cinema_reports enable row level security;
alter table public.ozara_trending_videos enable row level security;
alter table public.ozara_shop_stores enable row level security;
alter table public.ozara_shop_products enable row level security;
alter table public.ozara_ads enable row level security;
alter table public.ozara_app_config enable row level security;
alter table public.ozara_country_controls enable row level security;
alter table public.ozara_app_releases enable row level security;
alter table public.ozara_announcements enable row level security;
alter table public.ozara_blocked_links enable row level security;
alter table public.ozara_link_events enable row level security;
alter table public.ozara_admin_audit_logs enable row level security;
alter table public.ozara_global_stats enable row level security;

-- =============================================================================
-- 9. ZERO-TRUST ROW LEVEL SECURITY POLICIES
-- =============================================================================

-- --- ozara_users ---
drop policy if exists "users_select_owner_or_admin" on public.ozara_users;
create policy "users_select_owner_or_admin" on public.ozara_users
  for select using (uid = public.current_uid() or public.is_boss_admin());

drop policy if exists "users_insert_owner" on public.ozara_users;
create policy "users_insert_owner" on public.ozara_users
  for insert with check (
    public.is_boss_admin()
    or (
      public.is_signed_in()
      and uid = public.current_uid()
      and is_admin = false
      and is_banned = false
      and is_suspended = false
      and is_verified = false
      and has_blue_tick = false
    )
  );

drop policy if exists "users_update_owner_or_admin" on public.ozara_users;
create policy "users_update_owner_or_admin" on public.ozara_users
  for update using (uid = public.current_uid() or public.is_boss_admin())
  with check (uid = public.current_uid() or public.is_boss_admin());

drop policy if exists "users_delete_owner_or_admin" on public.ozara_users;
create policy "users_delete_owner_or_admin" on public.ozara_users
  for delete using (uid = public.current_uid() or public.is_boss_admin());

-- Guard privileged, moderation, and ownership columns against non-owner/non-admin edits
create or replace function public.guard_user_update()
returns trigger
language plpgsql
as $$
begin
  if public.is_boss_admin() then
    return new;
  end if;
  new.uid := old.uid;
  new.email := old.email;
  new.is_admin := old.is_admin;
  new.role := old.role;
  new.is_verified := old.is_verified;
  new.has_blue_tick := old.has_blue_tick;
  new.is_suspended := old.is_suspended;
  new.suspended_reason := old.suspended_reason;
  new.is_banned := old.is_banned;
  new.banned_reason := old.banned_reason;
  return new;
end;
$$;

drop trigger if exists trg_guard_user_update on public.ozara_users;
create trigger trg_guard_user_update
  before update on public.ozara_users
  for each row execute function public.guard_user_update();

create or replace function public.guard_channel_update()
returns trigger
language plpgsql
as $$
declare
  actor text := public.current_uid();
  is_chat_mgr boolean := (
    old.owner_id = actor
    or old.created_by = actor
    or actor = any(old.admin_uids)
  );
  is_member boolean := (actor = any(old.member_uids));
begin
  if public.is_boss_admin() then
    return new;
  end if;

  -- Platform moderation & verification fields are always boss-admin only
  new.chat_id := old.chat_id;
  new.owner_id := old.owner_id;
  new.created_by := old.created_by;
  new.is_verified := old.is_verified;
  new.is_suspended := old.is_suspended;
  new.is_blocked := old.is_blocked;
  new.suspended_reason := old.suspended_reason;
  new.cinema_approved := old.cinema_approved;
  new.cinema_suspended := old.cinema_suspended;

  if is_chat_mgr then
    return new;
  end if;

  -- Regular members and joiners cannot alter chat settings, titles, admins, or merchant config
  new.title := old.title;
  new.chat_type := old.chat_type;
  new.kind := old.kind;
  new.description := old.description;
  new.admin_uids := old.admin_uids;
  new.is_public := old.is_public;
  new.who_can_send := old.who_can_send;
  new.who_can_edit := old.who_can_edit;
  new.who_can_add := old.who_can_add;
  new.approve_new_members := old.approve_new_members;
  new.approve_posts := old.approve_posts;
  new.allow_view_once := old.allow_view_once;
  new.disappearing_sec := old.disappearing_sec;
  new.slow_mode_sec := old.slow_mode_sec;
  new.invite_code := old.invite_code;
  new.group_color := old.group_color;
  new.avatar_data := old.avatar_data;
  new.banner_data := old.banner_data;
  new.group_whatsapp := old.group_whatsapp;
  new.group_location := old.group_location;
  new.cinema_owner_id := old.cinema_owner_id;
  new.cinema_name := old.cinema_name;
  new.cinema_welcome_message := old.cinema_welcome_message;
  new.mtn_merchant_code := old.mtn_merchant_code;
  new.airtel_merchant_code := old.airtel_merchant_code;
  new.merchant_name := old.merchant_name;
  new.single_movie_price_ugx := old.single_movie_price_ugx;
  new.plan_prices_ugx := old.plan_prices_ugx;
  new.plan_enabled := old.plan_enabled;
  new.board_names := old.board_names;
  new.cinema_layout := old.cinema_layout;
  new.featured_movie_id := old.featured_movie_id;
  new.show_movie_price := old.show_movie_price;
  new.show_movie_rating := old.show_movie_rating;
  new.show_movie_views := old.show_movie_views;

  if actor = any(new.member_uids) and not (actor = any(old.member_uids)) and not old.approve_new_members then
    new.member_uids := array_append(array_remove(old.member_uids, actor), actor);
  elsif not (actor = any(new.member_uids)) and (actor = any(old.member_uids)) then
    new.member_uids := array_remove(old.member_uids, actor);
  else
    new.member_uids := old.member_uids;
  end if;

  if actor = any(new.pending_member_uids) and not (actor = any(old.pending_member_uids)) then
    new.pending_member_uids := array_append(array_remove(old.pending_member_uids, actor), actor);
  elsif not (actor = any(new.pending_member_uids)) and (actor = any(old.pending_member_uids)) then
    new.pending_member_uids := array_remove(old.pending_member_uids, actor);
  else
    new.pending_member_uids := old.pending_member_uids;
  end if;
  new.member_count := coalesce(array_length(new.member_uids, 1), 0);

  if not is_member then
    -- Non-member joining a public/invite chat can only update membership/pending state
    new.typing_uids := old.typing_uids;
    new.pinned_message_id := old.pinned_message_id;
    new.pinned_message_text := old.pinned_message_text;
    new.pinned_message_preview := old.pinned_message_preview;
    new.pinned_by_name := old.pinned_by_name;
    new.last_message_preview := old.last_message_preview;
    new.last_sender_id := old.last_sender_id;
  end if;

  return new;
end;
$$;

drop trigger if exists trg_guard_channel_update on public.ozara_channels;
create trigger trg_guard_channel_update
  before update on public.ozara_channels
  for each row execute function public.guard_channel_update();

create or replace function public.guard_status_update()
returns trigger
language plpgsql
as $$
begin
  if public.is_boss_admin() or old.user_id = public.current_uid() then
    return new;
  end if;
  new.user_id := old.user_id;
  new.username := old.username;
  new.caption := old.caption;
  new.media_type := old.media_type;
  new.media_url := old.media_url;
  new.bg_color_hex := old.bg_color_hex;
  new.overlay_text := old.overlay_text;
  new.privacy_mode := old.privacy_mode;
  new.allowed_uids := old.allowed_uids;
  new.excluded_uids := old.excluded_uids;
  new.is_verified := old.is_verified;
  new.active := old.active;
  new.expires_at := old.expires_at;
  return new;
end;
$$;

drop trigger if exists trg_guard_status_update on public.ozara_statuses;
create trigger trg_guard_status_update
  before update on public.ozara_statuses
  for each row execute function public.guard_status_update();

create or replace function public.guard_message_update()
returns trigger
language plpgsql
as $$
begin
  if public.is_boss_admin() or old.sender_id = public.current_uid() then
    return new;
  end if;
  new.chat_id := old.chat_id;
  new.sender_id := old.sender_id;
  new.sender_name := old.sender_name;
  new.text := old.text;
  new.media_url := old.media_url;
  new.is_edited := old.is_edited;
  new.is_deleted := old.is_deleted;
  new.edited_at := old.edited_at;
  new.disappear_at_ms := old.disappear_at_ms;
  if new.ciphertext_b64 <> 'VIEWED' then
    new.ciphertext_b64 := old.ciphertext_b64;
  end if;
  return new;
end;
$$;

drop trigger if exists trg_guard_message_update on public.ozara_messages;
create trigger trg_guard_message_update
  before update on public.ozara_messages
  for each row execute function public.guard_message_update();

create or replace function public.guard_engagement_update()
returns trigger
language plpgsql
as $$
begin
  if public.is_boss_admin() then
    return new;
  end if;

  if tg_table_name = 'ozara_watch_together_rooms' and old.host_id <> public.current_uid() then
    new.id := old.id;
    new.room_code := old.room_code;
    new.channel_id := old.channel_id;
    new.channel_name := old.channel_name;
    new.host_id := old.host_id;
    new.host_name := old.host_name;
    new.active := old.active;
  elsif tg_table_name = 'ozara_trending_videos' and old.uploader_uid <> public.current_uid() then
    new.id := old.id;
    new.uploader_uid := old.uploader_uid;
    new.youtube_video_id := old.youtube_video_id;
    new.title := old.title;
    new.category := old.category;
  elsif tg_table_name = 'ozara_shop_stores' then
    new.is_verified := old.is_verified;
    if old.owner_uid <> public.current_uid() then
      new.id := old.id;
      new.owner_uid := old.owner_uid;
      new.store_name := old.store_name;
      new.description := old.description;
      new.logo_url := old.logo_url;
      new.country_code := old.country_code;
    end if;
  elsif tg_table_name = 'ozara_shop_products' and old.seller_uid <> public.current_uid() then
    new.id := old.id;
    new.store_id := old.store_id;
    new.seller_uid := old.seller_uid;
    new.title := old.title;
    new.description := old.description;
    new.image_url := old.image_url;
    new.price_ugx := old.price_ugx;
    new.category := old.category;
  end if;

  return new;
end;
$$;

drop trigger if exists trg_guard_watch_rooms on public.ozara_watch_together_rooms;
create trigger trg_guard_watch_rooms
  before update on public.ozara_watch_together_rooms
  for each row execute function public.guard_engagement_update();

drop trigger if exists trg_guard_trending_videos on public.ozara_trending_videos;
create trigger trg_guard_trending_videos
  before update on public.ozara_trending_videos
  for each row execute function public.guard_engagement_update();

drop trigger if exists trg_guard_shop_stores on public.ozara_shop_stores;
create trigger trg_guard_shop_stores
  before update on public.ozara_shop_stores
  for each row execute function public.guard_engagement_update();

drop trigger if exists trg_guard_shop_products on public.ozara_shop_products;
create trigger trg_guard_shop_products
  before update on public.ozara_shop_products
  for each row execute function public.guard_engagement_update();

-- --- ozara_directory ---
drop policy if exists "directory_select_signed_in" on public.ozara_directory;
create policy "directory_select_signed_in" on public.ozara_directory
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "directory_insert_owner" on public.ozara_directory;
create policy "directory_insert_owner" on public.ozara_directory
  for insert with check (
    public.is_boss_admin()
    or (public.is_signed_in() and uid = public.current_uid() and verified_black_star = false and account_status = 'ACTIVE')
  );

drop policy if exists "directory_update_owner_or_admin" on public.ozara_directory;
create policy "directory_update_owner_or_admin" on public.ozara_directory
  for update using (uid = public.current_uid() or public.is_boss_admin())
  with check (uid = public.current_uid() or public.is_boss_admin());

create or replace function public.guard_directory_update()
returns trigger
language plpgsql
as $$
begin
  if public.is_boss_admin() then
    return new;
  end if;
  new.uid := old.uid;
  new.verified_black_star := old.verified_black_star;
  new.account_status := old.account_status;
  return new;
end;
$$;

drop trigger if exists trg_guard_directory_update on public.ozara_directory;
create trigger trg_guard_directory_update
  before update on public.ozara_directory
  for each row execute function public.guard_directory_update();

drop policy if exists "directory_delete_owner_or_admin" on public.ozara_directory;
create policy "directory_delete_owner_or_admin" on public.ozara_directory
  for delete using (uid = public.current_uid() or public.is_boss_admin());

-- --- ozara_numbers ---
drop policy if exists "numbers_select_signed_in" on public.ozara_numbers;
create policy "numbers_select_signed_in" on public.ozara_numbers
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "numbers_insert_owner" on public.ozara_numbers;
create policy "numbers_insert_owner" on public.ozara_numbers
  for insert with check (public.is_signed_in() and uid = public.current_uid());

-- --- ozara_fcm_devices ---
drop policy if exists "fcm_select_owner_or_admin" on public.ozara_fcm_devices;
create policy "fcm_select_owner_or_admin" on public.ozara_fcm_devices
  for select using (uid = public.current_uid() or public.is_boss_admin());

drop policy if exists "fcm_write_owner_or_admin" on public.ozara_fcm_devices;
create policy "fcm_write_owner_or_admin" on public.ozara_fcm_devices
  for all using (uid = public.current_uid() or public.is_boss_admin())
  with check (uid = public.current_uid() or public.is_boss_admin());

-- --- ozara_channels (Chats / Groups / Channels / Communities / Cinema) ---
drop policy if exists "channels_select_member_or_public" on public.ozara_channels;
create policy "channels_select_member_or_public" on public.ozara_channels
  for select using (
    is_public = true
    or (public.is_signed_in() and public.current_uid() = any(member_uids))
    or public.is_boss_admin()
  );

drop policy if exists "channels_insert_creator" on public.ozara_channels;
create policy "channels_insert_creator" on public.ozara_channels
  for insert with check (
    public.is_boss_admin()
    or (
      public.is_signed_in()
      and owner_id = public.current_uid()
      and created_by = public.current_uid()
      and public.current_uid() = any(member_uids)
      and is_verified = false
      and is_blocked = false
    )
  );

drop policy if exists "channels_update_member_or_admin" on public.ozara_channels;
create policy "channels_update_member_or_admin" on public.ozara_channels
  for update using (
    public.is_boss_admin()
    or (public.is_signed_in() and (public.current_uid() = any(member_uids) or is_public = true or invite_code <> ''))
  )
  with check (
    public.is_boss_admin()
    or public.is_signed_in()
  );

drop policy if exists "channels_delete_owner_or_admin" on public.ozara_channels;
create policy "channels_delete_owner_or_admin" on public.ozara_channels
  for delete using (
    public.is_boss_admin()
    or owner_id = public.current_uid()
    or created_by = public.current_uid()
    or (chat_type = 'DIRECT' and public.current_uid() = any(member_uids))
  );

-- --- ozara_chat_user_state ---
drop policy if exists "chat_user_state_owner" on public.ozara_chat_user_state;
create policy "chat_user_state_owner" on public.ozara_chat_user_state
  for all using (uid = public.current_uid() or public.is_boss_admin())
  with check (uid = public.current_uid() or public.is_boss_admin());

-- --- ozara_messages ---
drop policy if exists "messages_select_member" on public.ozara_messages;
create policy "messages_select_member" on public.ozara_messages
  for select using (public.is_chat_member(chat_id) or public.is_boss_admin());

drop policy if exists "messages_insert_member" on public.ozara_messages;
create policy "messages_insert_member" on public.ozara_messages
  for insert with check (
    public.is_boss_admin()
    or (
      public.is_signed_in()
      and sender_id = public.current_uid()
      and public.is_chat_member(chat_id)
    )
  );

drop policy if exists "messages_update_member" on public.ozara_messages;
create policy "messages_update_member" on public.ozara_messages
  for update using (public.is_chat_member(chat_id) or public.is_boss_admin())
  with check (public.is_chat_member(chat_id) or public.is_boss_admin());

drop policy if exists "messages_delete_sender_or_owner" on public.ozara_messages;
create policy "messages_delete_sender_or_owner" on public.ozara_messages
  for delete using (
    public.is_boss_admin()
    or sender_id = public.current_uid()
    or public.is_chat_admin(chat_id)
    or (public.is_chat_member(chat_id) and delivery_state in ('DELIVERED', 'READ'))
  );

-- --- ozara_chat_pending_posts ---
drop policy if exists "pending_posts_select_member" on public.ozara_chat_pending_posts;
create policy "pending_posts_select_member" on public.ozara_chat_pending_posts
  for select using (public.is_chat_member(chat_id) or public.is_boss_admin());

drop policy if exists "pending_posts_insert_author" on public.ozara_chat_pending_posts;
create policy "pending_posts_insert_author" on public.ozara_chat_pending_posts
  for insert with check (author_id = public.current_uid() and public.is_chat_member(chat_id));

drop policy if exists "pending_posts_update_admin" on public.ozara_chat_pending_posts;
create policy "pending_posts_update_admin" on public.ozara_chat_pending_posts
  for update using (public.is_chat_admin(chat_id) or public.is_boss_admin())
  with check (public.is_chat_admin(chat_id) or public.is_boss_admin());

drop policy if exists "pending_posts_delete_author_or_admin" on public.ozara_chat_pending_posts;
create policy "pending_posts_delete_author_or_admin" on public.ozara_chat_pending_posts
  for delete using (author_id = public.current_uid() or public.is_chat_admin(chat_id) or public.is_boss_admin());

-- --- ozara_chat_requests ---
drop policy if exists "chat_requests_select_participant" on public.ozara_chat_requests;
create policy "chat_requests_select_participant" on public.ozara_chat_requests
  for select using (public.current_uid() = any(participant_uids) or public.is_boss_admin());

drop policy if exists "chat_requests_insert_sender" on public.ozara_chat_requests;
create policy "chat_requests_insert_sender" on public.ozara_chat_requests
  for insert with check (
    public.is_signed_in()
    and from_uid = public.current_uid()
    and public.current_uid() = any(participant_uids)
    and status = 'PENDING'
  );

drop policy if exists "chat_requests_update_participant" on public.ozara_chat_requests;
create policy "chat_requests_update_participant" on public.ozara_chat_requests
  for update using (public.current_uid() = any(participant_uids) or public.is_boss_admin())
  with check (public.current_uid() = any(participant_uids) or public.is_boss_admin());

drop policy if exists "chat_requests_delete_participant" on public.ozara_chat_requests;
create policy "chat_requests_delete_participant" on public.ozara_chat_requests
  for delete using (public.current_uid() = any(participant_uids) or public.is_boss_admin());

-- --- ozara_universal_messages ---
drop policy if exists "universal_select_active" on public.ozara_universal_messages;
create policy "universal_select_active" on public.ozara_universal_messages
  for select using (public.is_signed_in() and (active = true or public.is_boss_admin()));

drop policy if exists "universal_insert_sender" on public.ozara_universal_messages;
create policy "universal_insert_sender" on public.ozara_universal_messages
  for insert with check (public.is_signed_in() and sender_id = public.current_uid());

drop policy if exists "universal_modify_sender_or_admin" on public.ozara_universal_messages;
create policy "universal_modify_sender_or_admin" on public.ozara_universal_messages
  for update using (sender_id = public.current_uid() or public.is_boss_admin())
  with check (sender_id = public.current_uid() or public.is_boss_admin());

drop policy if exists "universal_delete_sender_or_admin" on public.ozara_universal_messages;
create policy "universal_delete_sender_or_admin" on public.ozara_universal_messages
  for delete using (sender_id = public.current_uid() or public.is_boss_admin());

-- --- ozara_statuses ---
drop policy if exists "statuses_select_active" on public.ozara_statuses;
create policy "statuses_select_active" on public.ozara_statuses
  for select using (
    public.is_boss_admin()
    or user_id = public.current_uid()
    or (
      public.is_signed_in()
      and active = true
      and not (public.current_uid() = any(excluded_uids))
      and (privacy_mode <> 'ONLY_SHARE' or public.current_uid() = any(allowed_uids))
    )
  );

drop policy if exists "statuses_insert_owner" on public.ozara_statuses;
create policy "statuses_insert_owner" on public.ozara_statuses
  for insert with check (public.is_signed_in() and user_id = public.current_uid());

drop policy if exists "statuses_update_signed_in" on public.ozara_statuses;
create policy "statuses_update_signed_in" on public.ozara_statuses
  for update using (public.is_signed_in() or public.is_boss_admin())
  with check (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "statuses_delete_owner_or_admin" on public.ozara_statuses;
create policy "statuses_delete_owner_or_admin" on public.ozara_statuses
  for delete using (user_id = public.current_uid() or public.is_boss_admin());

-- --- ozara_calls & ozara_call_candidates ---
drop policy if exists "calls_select_participant" on public.ozara_calls;
create policy "calls_select_participant" on public.ozara_calls
  for select using (
    caller_id = public.current_uid()
    or receiver_id = public.current_uid()
    or public.is_boss_admin()
  );

drop policy if exists "calls_insert_caller" on public.ozara_calls;
create policy "calls_insert_caller" on public.ozara_calls
  for insert with check (public.is_signed_in() and caller_id = public.current_uid());

drop policy if exists "calls_update_participant" on public.ozara_calls;
create policy "calls_update_participant" on public.ozara_calls
  for update using (
    caller_id = public.current_uid()
    or receiver_id = public.current_uid()
    or public.is_boss_admin()
  )
  with check (
    caller_id = public.current_uid()
    or receiver_id = public.current_uid()
    or public.is_boss_admin()
  );

drop policy if exists "calls_delete_admin" on public.ozara_calls;
create policy "calls_delete_admin" on public.ozara_calls
  for delete using (public.is_boss_admin());

drop policy if exists "call_candidates_select_participant" on public.ozara_call_candidates;
create policy "call_candidates_select_participant" on public.ozara_call_candidates
  for select using (
    public.is_boss_admin()
    or exists (
      select 1 from public.ozara_calls c
      where c.id = call_id
        and (c.caller_id = public.current_uid() or c.receiver_id = public.current_uid())
    )
  );

drop policy if exists "call_candidates_insert_participant" on public.ozara_call_candidates;
create policy "call_candidates_insert_participant" on public.ozara_call_candidates
  for insert with check (
    public.is_signed_in()
    and sender_id = public.current_uid()
    and exists (
      select 1 from public.ozara_calls c
      where c.id = call_id
        and (c.caller_id = public.current_uid() or c.receiver_id = public.current_uid())
    )
  );

drop policy if exists "call_candidates_admin_delete" on public.ozara_call_candidates;
create policy "call_candidates_admin_delete" on public.ozara_call_candidates
  for delete using (public.is_boss_admin());

-- --- ozara_call_logs ---
drop policy if exists "call_logs_owner" on public.ozara_call_logs;
create policy "call_logs_owner" on public.ozara_call_logs
  for all using (owner_uid = public.current_uid() or public.is_boss_admin())
  with check (owner_uid = public.current_uid() or public.is_boss_admin());

-- --- ozara_tv_channels ---
drop policy if exists "read_tv_channels" on public.ozara_tv_channels;
create policy "read_tv_channels" on public.ozara_tv_channels
  for select using (enabled = true or public.is_boss_admin());

drop policy if exists "write_tv_channels_admin" on public.ozara_tv_channels;
create policy "write_tv_channels_admin" on public.ozara_tv_channels
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

-- --- ozara_watch_together_rooms & messages ---
drop policy if exists "watch_rooms_select_signed_in" on public.ozara_watch_together_rooms;
create policy "watch_rooms_select_signed_in" on public.ozara_watch_together_rooms
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "watch_rooms_insert_host" on public.ozara_watch_together_rooms;
create policy "watch_rooms_insert_host" on public.ozara_watch_together_rooms
  for insert with check (
    public.is_signed_in()
    and host_id = public.current_uid()
    and public.current_uid() = any(participant_uids)
  );

drop policy if exists "watch_rooms_update_participant" on public.ozara_watch_together_rooms;
create policy "watch_rooms_update_participant" on public.ozara_watch_together_rooms
  for update using (public.is_signed_in() or public.is_boss_admin())
  with check (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "watch_rooms_delete_host_or_admin" on public.ozara_watch_together_rooms;
create policy "watch_rooms_delete_host_or_admin" on public.ozara_watch_together_rooms
  for delete using (host_id = public.current_uid() or public.is_boss_admin());

drop policy if exists "watch_msgs_select_signed_in" on public.ozara_watch_together_messages;
create policy "watch_msgs_select_signed_in" on public.ozara_watch_together_messages
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "watch_msgs_insert_sender" on public.ozara_watch_together_messages;
create policy "watch_msgs_insert_sender" on public.ozara_watch_together_messages
  for insert with check (public.is_signed_in() and sender_id = public.current_uid());

drop policy if exists "watch_msgs_delete_sender_or_admin" on public.ozara_watch_together_messages;
create policy "watch_msgs_delete_sender_or_admin" on public.ozara_watch_together_messages
  for delete using (sender_id = public.current_uid() or public.is_boss_admin());

-- --- ozara_tv_vip_passes ---
drop policy if exists "vip_passes_select_owner_or_admin" on public.ozara_tv_vip_passes;
create policy "vip_passes_select_owner_or_admin" on public.ozara_tv_vip_passes
  for select using (uid = public.current_uid() or public.is_boss_admin());

drop policy if exists "vip_passes_write_admin" on public.ozara_tv_vip_passes;
create policy "vip_passes_write_admin" on public.ozara_tv_vip_passes
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

-- --- ozara_stickers ---
drop policy if exists "stickers_select_owner_or_public" on public.ozara_stickers;
create policy "stickers_select_owner_or_public" on public.ozara_stickers
  for select using (is_public = true or owner_uid = public.current_uid() or public.is_boss_admin());

drop policy if exists "stickers_write_owner" on public.ozara_stickers;
create policy "stickers_write_owner" on public.ozara_stickers
  for all using (owner_uid = public.current_uid() or public.is_boss_admin())
  with check (owner_uid = public.current_uid() or public.is_boss_admin());

-- --- ozara_cinema_applications / movies / reports ---
drop policy if exists "cinema_apps_select_owner_or_admin" on public.ozara_cinema_applications;
create policy "cinema_apps_select_owner_or_admin" on public.ozara_cinema_applications
  for select using (applicant_uid = public.current_uid() or public.is_boss_admin());

drop policy if exists "cinema_apps_insert_owner" on public.ozara_cinema_applications;
create policy "cinema_apps_insert_owner" on public.ozara_cinema_applications
  for insert with check (public.is_signed_in() and applicant_uid = public.current_uid() and status = 'PENDING');

drop policy if exists "cinema_apps_admin_modify" on public.ozara_cinema_applications;
create policy "cinema_apps_admin_modify" on public.ozara_cinema_applications
  for update using (public.is_boss_admin())
  with check (public.is_boss_admin());

drop policy if exists "cinema_apps_admin_delete" on public.ozara_cinema_applications;
create policy "cinema_apps_admin_delete" on public.ozara_cinema_applications
  for delete using (public.is_boss_admin());

drop policy if exists "cinema_movies_select_signed_in" on public.ozara_cinema_movies;
create policy "cinema_movies_select_signed_in" on public.ozara_cinema_movies
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "cinema_movies_insert_signed_in" on public.ozara_cinema_movies;
create policy "cinema_movies_insert_signed_in" on public.ozara_cinema_movies
  for insert with check (public.is_signed_in() and uploader_id = public.current_uid());

drop policy if exists "cinema_movies_update_uploader_or_admin" on public.ozara_cinema_movies;
create policy "cinema_movies_update_uploader_or_admin" on public.ozara_cinema_movies
  for update using (uploader_id = public.current_uid() or public.is_boss_admin())
  with check (uploader_id = public.current_uid() or public.is_boss_admin());

drop policy if exists "cinema_movies_delete_uploader_or_admin" on public.ozara_cinema_movies;
create policy "cinema_movies_delete_uploader_or_admin" on public.ozara_cinema_movies
  for delete using (uploader_id = public.current_uid() or public.is_boss_admin());

drop policy if exists "cinema_reports_select_owner_or_admin" on public.ozara_cinema_reports;
create policy "cinema_reports_select_owner_or_admin" on public.ozara_cinema_reports
  for select using (reporter_id = public.current_uid() or public.is_boss_admin());

drop policy if exists "cinema_reports_insert_reporter" on public.ozara_cinema_reports;
create policy "cinema_reports_insert_reporter" on public.ozara_cinema_reports
  for insert with check (public.is_signed_in() and reporter_id = public.current_uid() and status = 'OPEN');

drop policy if exists "cinema_reports_admin_modify" on public.ozara_cinema_reports;
create policy "cinema_reports_admin_modify" on public.ozara_cinema_reports
  for update using (public.is_boss_admin())
  with check (public.is_boss_admin());

drop policy if exists "cinema_reports_admin_delete" on public.ozara_cinema_reports;
create policy "cinema_reports_admin_delete" on public.ozara_cinema_reports
  for delete using (public.is_boss_admin());

-- --- ozara_trending_videos, shop stores/products, ads ---
drop policy if exists "trending_select_signed_in" on public.ozara_trending_videos;
create policy "trending_select_signed_in" on public.ozara_trending_videos
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "trending_insert_uploader" on public.ozara_trending_videos;
create policy "trending_insert_uploader" on public.ozara_trending_videos
  for insert with check (public.is_signed_in() and (uploader_uid = public.current_uid() or public.is_boss_admin()));

drop policy if exists "trending_update_signed_in" on public.ozara_trending_videos;
create policy "trending_update_signed_in" on public.ozara_trending_videos
  for update using (public.is_signed_in() or public.is_boss_admin())
  with check (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "trending_delete_uploader_or_admin" on public.ozara_trending_videos;
create policy "trending_delete_uploader_or_admin" on public.ozara_trending_videos
  for delete using (uploader_uid = public.current_uid() or public.is_boss_admin());

drop policy if exists "shop_stores_select_signed_in" on public.ozara_shop_stores;
create policy "shop_stores_select_signed_in" on public.ozara_shop_stores
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "shop_stores_insert_owner" on public.ozara_shop_stores;
create policy "shop_stores_insert_owner" on public.ozara_shop_stores
  for insert with check (public.is_signed_in() and (owner_uid = public.current_uid() or public.is_boss_admin()));

drop policy if exists "shop_stores_update_signed_in" on public.ozara_shop_stores;
create policy "shop_stores_update_signed_in" on public.ozara_shop_stores
  for update using (public.is_signed_in() or public.is_boss_admin())
  with check (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "shop_stores_delete_owner_or_admin" on public.ozara_shop_stores;
create policy "shop_stores_delete_owner_or_admin" on public.ozara_shop_stores
  for delete using (owner_uid = public.current_uid() or public.is_boss_admin());

drop policy if exists "shop_products_select_signed_in" on public.ozara_shop_products;
create policy "shop_products_select_signed_in" on public.ozara_shop_products
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "shop_products_insert_seller" on public.ozara_shop_products;
create policy "shop_products_insert_seller" on public.ozara_shop_products
  for insert with check (public.is_signed_in() and (seller_uid = public.current_uid() or public.is_boss_admin()));

drop policy if exists "shop_products_update_signed_in" on public.ozara_shop_products;
create policy "shop_products_update_signed_in" on public.ozara_shop_products
  for update using (public.is_signed_in() or public.is_boss_admin())
  with check (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "shop_products_delete_seller_or_admin" on public.ozara_shop_products;
create policy "shop_products_delete_seller_or_admin" on public.ozara_shop_products
  for delete using (seller_uid = public.current_uid() or public.is_boss_admin());

drop policy if exists "ads_select_signed_in" on public.ozara_ads;
create policy "ads_select_signed_in" on public.ozara_ads
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "ads_write_admin" on public.ozara_ads;
create policy "ads_write_admin" on public.ozara_ads
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

-- --- Admin Config, Country Controls, Releases, Announcements, Link Moderation, Audit ---
drop policy if exists "app_config_select_signed_in" on public.ozara_app_config;
create policy "app_config_select_signed_in" on public.ozara_app_config
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "app_config_write_admin" on public.ozara_app_config;
create policy "app_config_write_admin" on public.ozara_app_config
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

drop policy if exists "country_controls_select_signed_in" on public.ozara_country_controls;
create policy "country_controls_select_signed_in" on public.ozara_country_controls
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "country_controls_write_admin" on public.ozara_country_controls;
create policy "country_controls_write_admin" on public.ozara_country_controls
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

drop policy if exists "app_releases_select_signed_in" on public.ozara_app_releases;
create policy "app_releases_select_signed_in" on public.ozara_app_releases
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "app_releases_write_admin" on public.ozara_app_releases;
create policy "app_releases_write_admin" on public.ozara_app_releases
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

drop policy if exists "read_announcements" on public.ozara_announcements;
create policy "read_announcements" on public.ozara_announcements
  for select using (active = true or public.is_boss_admin());

drop policy if exists "write_announcements_admin" on public.ozara_announcements;
create policy "write_announcements_admin" on public.ozara_announcements
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

drop policy if exists "read_blocked_links" on public.ozara_blocked_links;
create policy "read_blocked_links" on public.ozara_blocked_links
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "write_blocked_links_admin" on public.ozara_blocked_links;
create policy "write_blocked_links_admin" on public.ozara_blocked_links
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

drop policy if exists "link_events_select_admin" on public.ozara_link_events;
create policy "link_events_select_admin" on public.ozara_link_events
  for select using (public.is_boss_admin());

drop policy if exists "link_events_insert_reporter" on public.ozara_link_events;
create policy "link_events_insert_reporter" on public.ozara_link_events
  for insert with check (public.is_signed_in() and reporter_uid = public.current_uid());

drop policy if exists "link_events_admin_modify" on public.ozara_link_events;
create policy "link_events_admin_modify" on public.ozara_link_events
  for update using (public.is_boss_admin())
  with check (public.is_boss_admin());

drop policy if exists "link_events_admin_delete" on public.ozara_link_events;
create policy "link_events_admin_delete" on public.ozara_link_events
  for delete using (public.is_boss_admin());

drop policy if exists "audit_logs_admin_only" on public.ozara_admin_audit_logs;
create policy "audit_logs_admin_only" on public.ozara_admin_audit_logs
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

drop policy if exists "global_stats_select_signed_in" on public.ozara_global_stats;
create policy "global_stats_select_signed_in" on public.ozara_global_stats
  for select using (public.is_signed_in() or public.is_boss_admin());

drop policy if exists "global_stats_write_admin" on public.ozara_global_stats;
create policy "global_stats_write_admin" on public.ozara_global_stats
  for all using (public.is_boss_admin())
  with check (public.is_boss_admin());

-- =============================================================================
-- 10. SUPABASE REALTIME PUBLICATION & REPLICA IDENTITY
-- =============================================================================

alter table public.ozara_directory replica identity full;
alter table public.ozara_channels replica identity full;
alter table public.ozara_messages replica identity full;
alter table public.ozara_chat_pending_posts replica identity full;
alter table public.ozara_chat_requests replica identity full;
alter table public.ozara_universal_messages replica identity full;
alter table public.ozara_statuses replica identity full;
alter table public.ozara_calls replica identity full;
alter table public.ozara_call_candidates replica identity full;
alter table public.ozara_tv_channels replica identity full;
alter table public.ozara_watch_together_rooms replica identity full;
alter table public.ozara_watch_together_messages replica identity full;
alter table public.ozara_country_controls replica identity full;
alter table public.ozara_app_config replica identity full;
alter table public.ozara_announcements replica identity full;
alter table public.ozara_blocked_links replica identity full;

do $$
declare
  rt_table text;
begin
  if not exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    create publication supabase_realtime;
  end if;

  foreach rt_table in array array[
    'ozara_directory',
    'ozara_channels',
    'ozara_messages',
    'ozara_chat_pending_posts',
    'ozara_chat_requests',
    'ozara_universal_messages',
    'ozara_statuses',
    'ozara_calls',
    'ozara_call_candidates',
    'ozara_tv_channels',
    'ozara_watch_together_rooms',
    'ozara_watch_together_messages',
    'ozara_country_controls',
    'ozara_app_config',
    'ozara_announcements',
    'ozara_blocked_links'
  ]
  loop
    if not exists (
      select 1
      from pg_publication_tables
      where pubname = 'supabase_realtime'
        and schemaname = 'public'
        and tablename = rt_table
    ) then
      execute format('alter publication supabase_realtime add table public.%I;', rt_table);
    end if;
  end loop;
end $$;

-- =============================================================================
-- 11. SUPABASE STORAGE BUCKETS & ACCESS POLICIES (AVATARS, MEDIA, STATUSES)
-- =============================================================================

insert into storage.buckets (id, name, public)
values
  ('avatars', 'avatars', true),
  ('chat-media', 'chat-media', false),
  ('statuses', 'statuses', true),
  ('stickers', 'stickers', true)
on conflict (id) do nothing;

drop policy if exists "storage_avatars_read" on storage.objects;
create policy "storage_avatars_read" on storage.objects
  for select using (bucket_id in ('avatars', 'statuses', 'stickers') and public.is_signed_in());

drop policy if exists "storage_chat_media_read" on storage.objects;
create policy "storage_chat_media_read" on storage.objects
  for select using (
    bucket_id = 'chat-media'
    and (
      public.is_boss_admin()
      or public.is_chat_member((storage.foldername(name))[1])
      or owner_id::text = public.current_uid()
    )
  );

drop policy if exists "storage_media_upload" on storage.objects;
create policy "storage_media_upload" on storage.objects
  for insert with check (
    public.is_signed_in()
    and (
      public.is_boss_admin()
      or (bucket_id in ('avatars', 'statuses', 'stickers') and (storage.foldername(name))[1] = public.current_uid())
      or (bucket_id = 'chat-media' and public.is_chat_member((storage.foldername(name))[1]))
    )
  );

drop policy if exists "storage_media_delete" on storage.objects;
create policy "storage_media_delete" on storage.objects
  for delete using (
    public.is_boss_admin()
    or owner_id::text = public.current_uid()
  );
