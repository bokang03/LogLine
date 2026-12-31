CREATE TABLE users (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  social_provider text NOT NULL CHECK (social_provider IN ('KAKAO','GOOGLE','LOCAL')),
  social_id text NOT NULL CHECK (char_length(social_id) BETWEEN 1 AND 255),
  nickname text NOT NULL CHECK (char_length(nickname) BETWEEN 1 AND 20),
  handle text UNIQUE CHECK (handle ~ '^[a-z0-9_]{3,20}$'),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (social_provider, social_id)
);

CREATE TABLE blogs (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users ON DELETE CASCADE,
  platform text NOT NULL CHECK (platform IN ('NAVER','TISTORY','VELOG')),
  external_id text NOT NULL CHECK (external_id ~ '^[A-Za-z0-9_-]{2,32}$'),
  title text CHECK (char_length(title) <= 200),
  status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','VERIFIED')),
  verification_code text UNIQUE,
  code_expires_at timestamptz,
  code_last_checked_at timestamptz,
  verified_at timestamptz,
  sync_state text NOT NULL DEFAULT 'ACTIVE' CHECK (sync_state IN ('ACTIVE','PAUSED')),
  content_hash bytea CHECK (octet_length(content_hash) = 32),
  next_sync_at timestamptz,
  last_synced_at timestamptz,
  last_error text,
  failure_count int NOT NULL DEFAULT 0 CHECK (failure_count >= 0),
  lease_token uuid,
  lease_until timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (user_id, platform, external_id),
  CHECK ((lease_token IS NULL) = (lease_until IS NULL)),
  CHECK (status <> 'PENDING' OR (verification_code IS NOT NULL AND code_expires_at IS NOT NULL)),
  CHECK (status <> 'VERIFIED' OR (verified_at IS NOT NULL AND next_sync_at IS NOT NULL AND verification_code IS NULL))
);
-- 인증된 주인은 블로그마다 한 명
CREATE UNIQUE INDEX uq_blogs_verified_owner ON blogs (platform, external_id) WHERE status = 'VERIFIED';
CREATE INDEX ix_blogs_due ON blogs (platform, next_sync_at) WHERE status = 'VERIFIED' AND sync_state = 'ACTIVE';

CREATE TABLE posts_meta (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  blog_id bigint NOT NULL REFERENCES blogs ON DELETE CASCADE,
  original_url text NOT NULL CHECK (original_url LIKE 'https://%' AND octet_length(original_url) <= 2000),
  title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 300),
  summary text NOT NULL DEFAULT '' CHECK (char_length(summary) <= 100),
  thumbnail_url text CHECK (thumbnail_url LIKE 'https://%' AND octet_length(thumbnail_url) <= 2000),
  tags_json jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(tags_json) = 'array'),
  published_at timestamptz NOT NULL,
  missing_since timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (blog_id, original_url)
);
CREATE INDEX ix_posts_blog_published ON posts_meta (blog_id, published_at DESC, id DESC);
CREATE INDEX ix_posts_url ON posts_meta (original_url);
CREATE INDEX ix_posts_missing ON posts_meta (missing_since) WHERE missing_since IS NOT NULL;

CREATE TABLE timelines (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users ON DELETE CASCADE,
  title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 50),
  slug text CHECK (slug ~ '^[a-z0-9]([a-z0-9-]{0,48}[a-z0-9])?$'),
  keywords_json jsonb NOT NULL CHECK (jsonb_typeof(keywords_json) = 'array' AND jsonb_array_length(keywords_json) BETWEEN 1 AND 20),
  min_score smallint NOT NULL DEFAULT 1 CHECK (min_score IN (1, 3)),
  visibility text NOT NULL DEFAULT 'PRIVATE' CHECK (visibility IN ('PRIVATE','UNLISTED','PUBLIC')),
  share_token text UNIQUE CHECK (char_length(share_token) = 22),
  share_blocked_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (user_id, slug),
  CHECK ((visibility = 'PRIVATE') = (share_token IS NULL)),
  CHECK (visibility <> 'PUBLIC' OR slug IS NOT NULL),
  CHECK (share_blocked_at IS NULL OR visibility = 'PRIVATE')
);

CREATE TABLE timeline_exclusions (
  timeline_id bigint NOT NULL REFERENCES timelines ON DELETE CASCADE,
  post_id bigint NOT NULL REFERENCES posts_meta ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (timeline_id, post_id)
);
CREATE INDEX ix_exclusions_post ON timeline_exclusions (post_id);

CREATE TABLE consents (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users ON DELETE CASCADE,
  blog_id bigint REFERENCES blogs ON DELETE CASCADE,
  type text NOT NULL CHECK (type IN ('TERMS','PRIVACY','AGE_14','BLOG_METADATA','BLOG_THUMBNAIL')),
  document_version text NOT NULL,
  agreed_at timestamptz NOT NULL DEFAULT now(),
  withdrawn_at timestamptz CHECK (withdrawn_at >= agreed_at),
  CHECK ((type LIKE 'BLOG\_%') = (blog_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_consents_active ON consents (user_id, type, blog_id) NULLS NOT DISTINCT WHERE withdrawn_at IS NULL;
CREATE INDEX ix_consents_blog ON consents (blog_id);

CREATE TABLE synonyms (
  keyword text NOT NULL,
  term text NOT NULL,
  sort_order smallint NOT NULL,
  PRIMARY KEY (keyword, term)
);

CREATE TABLE reports (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  receipt_no uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
  kind text NOT NULL CHECK (kind IN ('POST','TIMELINE','BLOG_OWNERSHIP')),
  target_url text NOT NULL CHECK (octet_length(target_url) <= 2000),
  timeline_id bigint REFERENCES timelines ON DELETE SET NULL,
  reporter_email text CHECK (char_length(reporter_email) <= 254),
  reason text NOT NULL CHECK (char_length(reason) BETWEEN 10 AND 1000),
  status text NOT NULL DEFAULT 'RECEIVED' CHECK (status IN ('RECEIVED','UPHELD','REJECTED')),
  created_at timestamptz NOT NULL DEFAULT now(),
  resolved_at timestamptz,
  CHECK ((status = 'RECEIVED') = (resolved_at IS NULL)),
  CHECK (timeline_id IS NULL OR kind = 'TIMELINE')
);
CREATE INDEX ix_reports_queue ON reports (status, created_at);
CREATE INDEX ix_reports_timeline ON reports (timeline_id) WHERE timeline_id IS NOT NULL;

CREATE TABLE post_blocks (
  original_url text PRIMARY KEY,
  state text NOT NULL CHECK (state IN ('BLOCKED','CLEARED')),
  updated_at timestamptz NOT NULL DEFAULT now()
);
