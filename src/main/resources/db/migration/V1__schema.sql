CREATE TABLE users (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  social_provider text NOT NULL CHECK (social_provider IN ('KAKAO','GOOGLE','LOCAL')),
  social_id text NOT NULL CHECK (char_length(social_id) BETWEEN 1 AND 255),
  nickname text NOT NULL CHECK (char_length(nickname) BETWEEN 1 AND 20),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (social_provider, social_id)
);
CREATE TABLE consents (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users ON DELETE CASCADE,
  type text NOT NULL CHECK (type IN ('TERMS','PRIVACY','AGE_14')),
  document_version text NOT NULL,
  agreed_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (user_id, type, document_version)
);
CREATE TABLE blogs (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL UNIQUE REFERENCES users ON DELETE CASCADE,
  handle text NOT NULL UNIQUE CHECK (handle ~ '^[a-z0-9_]{3,20}$'),
  name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 50),
  intro text NOT NULL DEFAULT '' CHECK (char_length(intro) <= 300),
  theme text NOT NULL DEFAULT 'BASIC' CHECK (theme IN ('BASIC','PAPER','NIGHT')),
  image_bytes bigint NOT NULL DEFAULT 0 CHECK (image_bytes >= 0),
  profile_suspended_at timestamptz,
  suspended_at timestamptz,
  suspension_reason text CHECK (char_length(suspension_reason) BETWEEN 10 AND 500),
  created_at timestamptz NOT NULL DEFAULT now(),
  CHECK ((profile_suspended_at IS NULL AND suspended_at IS NULL) = (suspension_reason IS NULL))
);
CREATE TABLE retired_handles (
  handle_hash bytea PRIMARY KEY CHECK (octet_length(handle_hash) = 32)
);
CREATE TABLE images (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  blog_id bigint NOT NULL REFERENCES blogs ON DELETE CASCADE,
  image_key text NOT NULL UNIQUE CHECK (image_key ~ '^[A-Za-z0-9_-]{22}$'),
  state text NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','READY')),
  content_type text NOT NULL CHECK (content_type IN ('image/jpeg','image/png','image/gif')),
  width int NOT NULL CHECK (width BETWEEN 1 AND 2560),
  height int NOT NULL CHECK (height BETWEEN 1 AND 2560),
  total_bytes bigint NOT NULL CHECK (total_bytes > 0),
  unused_since timestamptz DEFAULT now(),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (blog_id, id)
);
CREATE INDEX ix_images_unused ON images (unused_since) WHERE unused_since IS NOT NULL;
CREATE TABLE posts (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  blog_id bigint NOT NULL REFERENCES blogs ON DELETE CASCADE,
  client_key uuid NOT NULL,
  state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT','PUBLISHED')),
  visibility text NOT NULL DEFAULT 'PRIVATE' CHECK (visibility IN ('PUBLIC','UNLISTED','PRIVATE')),
  share_token text UNIQUE CHECK (share_token ~ '^[A-Za-z0-9_-]{22}$'),
  mode text CHECK (mode IN ('RICH','HTML')),
  title text CHECK (char_length(title) BETWEEN 1 AND 100),
  body_html text CHECK (octet_length(body_html) <= 512000),
  sanitizer_version int,
  body_search text,
  title_search text,
  tags_search text,
  summary text CHECK (char_length(summary) <= 150),
  cover_image_id bigint,
  event_date date,
  published_at timestamptz,
  edited_at timestamptz,
  timeline_date date GENERATED ALWAYS AS (COALESCE(event_date, (published_at AT TIME ZONE 'Asia/Seoul')::date)) STORED,
  last_publish_key uuid,
  version int NOT NULL DEFAULT 1,
  trashed_at timestamptz,
  suspended_at timestamptz,
  suspension_reason text CHECK (char_length(suspension_reason) BETWEEN 10 AND 500),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (blog_id, client_key),
  UNIQUE (blog_id, id),
  FOREIGN KEY (blog_id, cover_image_id) REFERENCES images (blog_id, id) ON DELETE SET NULL (cover_image_id),
  CHECK ((visibility = 'UNLISTED') = (share_token IS NOT NULL)),
  CHECK (state <> 'DRAFT' OR (visibility = 'PRIVATE' AND published_at IS NULL)),
  CHECK (state <> 'PUBLISHED' OR (mode IS NOT NULL AND title IS NOT NULL AND body_html IS NOT NULL AND sanitizer_version IS NOT NULL
    AND body_search IS NOT NULL AND title_search IS NOT NULL AND tags_search IS NOT NULL
    AND summary IS NOT NULL AND published_at IS NOT NULL)),
  CHECK ((suspended_at IS NULL) = (suspension_reason IS NULL))
);
ALTER TABLE posts ALTER COLUMN body_search SET COMPRESSION lz4;
CREATE INDEX ix_posts_blog_public ON posts (blog_id, published_at DESC, id DESC)
  WHERE state = 'PUBLISHED' AND visibility = 'PUBLIC' AND trashed_at IS NULL AND suspended_at IS NULL;
CREATE INDEX ix_posts_manage ON posts (blog_id, updated_at DESC, id DESC);
CREATE INDEX ix_posts_trash ON posts (trashed_at) WHERE trashed_at IS NOT NULL;
CREATE INDEX ix_posts_sanitizer ON posts (sanitizer_version) WHERE sanitizer_version IS NOT NULL;
CREATE INDEX ix_posts_cover ON posts (cover_image_id) WHERE cover_image_id IS NOT NULL;
CREATE TABLE post_drafts (
  post_id bigint PRIMARY KEY REFERENCES posts ON DELETE CASCADE,
  mode text NOT NULL CHECK (mode IN ('RICH','HTML')),
  title text NOT NULL DEFAULT '' CHECK (char_length(title) <= 100),
  body_html text NOT NULL DEFAULT '' CHECK (octet_length(body_html) <= 512000),
  sanitizer_version int NOT NULL,
  tags_json jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(tags_json) = 'array' AND jsonb_array_length(tags_json) <= 10),
  event_date date,
  cover_image_key text,
  saved_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE post_tags (
  post_id bigint NOT NULL REFERENCES posts ON DELETE CASCADE,
  tag text NOT NULL CHECK (char_length(tag) BETWEEN 1 AND 20),
  tag_key text NOT NULL,
  position smallint NOT NULL CHECK (position BETWEEN 0 AND 9),
  PRIMARY KEY (post_id, tag_key)
);
CREATE INDEX ix_post_tags_key ON post_tags (tag_key, post_id);
CREATE TABLE post_images (
  post_id bigint NOT NULL REFERENCES posts ON DELETE CASCADE,
  image_id bigint NOT NULL REFERENCES images DEFERRABLE INITIALLY DEFERRED,
  in_published boolean NOT NULL,
  in_draft boolean NOT NULL,
  PRIMARY KEY (post_id, image_id),
  CHECK (in_published OR in_draft)
);
CREATE INDEX ix_post_images_image ON post_images (image_id, post_id);
CREATE TABLE object_deletions (
  image_key text PRIMARY KEY,
  attempts int NOT NULL DEFAULT 0,
  next_attempt_at timestamptz NOT NULL DEFAULT now(),
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_object_deletions_due ON object_deletions (next_attempt_at);
CREATE FUNCTION queue_image_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO object_deletions (image_key, next_attempt_at)
  VALUES (OLD.image_key, CASE WHEN OLD.state = 'PENDING' THEN now() + interval '10 minutes' ELSE now() END)
  ON CONFLICT (image_key) DO NOTHING;
  UPDATE blogs SET image_bytes = image_bytes - OLD.total_bytes WHERE id = OLD.blog_id;
  RETURN NULL;
END $$;
CREATE TRIGGER trg_images_deleted AFTER DELETE ON images FOR EACH ROW EXECUTE FUNCTION queue_image_deletion();
CREATE TABLE timelines (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  blog_id bigint NOT NULL REFERENCES blogs ON DELETE CASCADE,
  title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 50),
  slug text CHECK (slug ~ '^[a-z0-9]([a-z0-9-]{0,48}[a-z0-9])?$'),
  keywords_json jsonb NOT NULL CHECK (jsonb_typeof(keywords_json) = 'array' AND jsonb_array_length(keywords_json) BETWEEN 1 AND 20),
  min_score smallint NOT NULL DEFAULT 1 CHECK (min_score IN (1, 3)),
  visibility text NOT NULL DEFAULT 'PRIVATE' CHECK (visibility IN ('PRIVATE','UNLISTED','PUBLIC')),
  share_token text UNIQUE CHECK (share_token ~ '^[A-Za-z0-9_-]{22}$'),
  suspended_at timestamptz,
  suspension_reason text CHECK (char_length(suspension_reason) BETWEEN 10 AND 500),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (blog_id, slug),
  CHECK ((visibility = 'UNLISTED') = (share_token IS NOT NULL)),
  CHECK (visibility <> 'PUBLIC' OR slug IS NOT NULL),
  CHECK (suspended_at IS NULL OR visibility = 'PRIVATE'),
  CHECK ((suspended_at IS NULL) = (suspension_reason IS NULL))
);
CREATE TABLE timeline_exclusions (
  timeline_id bigint NOT NULL REFERENCES timelines ON DELETE CASCADE,
  post_id bigint NOT NULL REFERENCES posts ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (timeline_id, post_id)
);
CREATE INDEX ix_exclusions_post ON timeline_exclusions (post_id);
CREATE TABLE synonyms (
  keyword text NOT NULL,
  term text NOT NULL,
  sort_order smallint NOT NULL,
  PRIMARY KEY (keyword, term)
);
CREATE TABLE reports (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  receipt_no uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
  kind text NOT NULL CHECK (kind IN ('POST','TIMELINE','BLOG')),
  blog_id bigint REFERENCES blogs ON DELETE SET NULL,
  post_id bigint REFERENCES posts ON DELETE SET NULL,
  timeline_id bigint REFERENCES timelines ON DELETE SET NULL,
  target_path text NOT NULL CHECK (char_length(target_path) <= 200),
  target_title text CHECK (char_length(target_title) <= 100),
  target_text text CHECK (char_length(target_text) <= 2000),
  reporter_email text CHECK (char_length(reporter_email) <= 254),
  reason text NOT NULL CHECK (char_length(reason) BETWEEN 10 AND 1000),
  status text NOT NULL DEFAULT 'RECEIVED' CHECK (status IN ('RECEIVED','UPHELD','REJECTED')),
  created_at timestamptz NOT NULL DEFAULT now(),
  resolved_at timestamptz,
  CHECK ((status = 'RECEIVED') = (resolved_at IS NULL)),
  CHECK (post_id IS NULL OR kind = 'POST'),
  CHECK (timeline_id IS NULL OR kind = 'TIMELINE')
);
CREATE INDEX ix_reports_queue ON reports (status, created_at);
CREATE INDEX ix_reports_blog ON reports (blog_id) WHERE blog_id IS NOT NULL;
CREATE INDEX ix_reports_post ON reports (post_id) WHERE post_id IS NOT NULL;
CREATE INDEX ix_reports_timeline ON reports (timeline_id) WHERE timeline_id IS NOT NULL;
