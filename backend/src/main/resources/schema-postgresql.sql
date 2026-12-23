CREATE TABLE IF NOT EXISTS cp_user (
  id VARCHAR(36) PRIMARY KEY,
  username VARCHAR(64) NOT NULL UNIQUE,
  password_hash VARCHAR(255) NOT NULL,
  created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS cp_resume (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  current_version_id VARCHAR(36),
  row_version BIGINT NOT NULL,
  deleted BOOLEAN NOT NULL,
  created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_resume_owner ON cp_resume(owner_id);

CREATE TABLE IF NOT EXISTS cp_resume_version (
  id VARCHAR(36) PRIMARY KEY,
  resume_id VARCHAR(36) NOT NULL,
  version_no INTEGER NOT NULL,
  content_json TEXT NOT NULL,
  sources_json TEXT NOT NULL,
  created_at VARCHAR(40) NOT NULL,
  UNIQUE(resume_id, version_no)
);

CREATE TABLE IF NOT EXISTS cp_idempotency (
  owner_id VARCHAR(36) NOT NULL,
  operation VARCHAR(140) NOT NULL,
  request_key VARCHAR(128) NOT NULL,
  request_hash VARCHAR(64) NOT NULL,
  result_id VARCHAR(36),
  status VARCHAR(24) NOT NULL,
  PRIMARY KEY(owner_id, operation, request_key)
);

CREATE TABLE IF NOT EXISTS cp_deletion (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  resume_id VARCHAR(36) NOT NULL,
  status VARCHAR(24) NOT NULL,
  created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS cp_resume_import (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  resume_id VARCHAR(36),
  status VARCHAR(24) NOT NULL,
  row_version BIGINT NOT NULL,
  deleted BOOLEAN NOT NULL,
  file_bytes BYTEA,
  content_json TEXT,
  sources_json TEXT,
  field_sources_json TEXT,
  safe_message VARCHAR(500),
  execution_id VARCHAR(36),
  deadline VARCHAR(40),
  confirmed_version_id VARCHAR(36),
  created_at VARCHAR(40) NOT NULL,
  expires_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_import_owner ON cp_resume_import(owner_id, created_at);
CREATE INDEX IF NOT EXISTS idx_import_status ON cp_resume_import(status, deleted);

CREATE TABLE IF NOT EXISTS cp_model_config (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  name VARCHAR(80) NOT NULL,
  provider VARCHAR(40) NOT NULL,
  base_url VARCHAR(500) NOT NULL,
  model_name VARCHAR(100) NOT NULL,
  timeout_seconds INTEGER NOT NULL,
  max_retries INTEGER NOT NULL,
  enabled BOOLEAN NOT NULL,
  encrypted_key TEXT,
  row_version BIGINT NOT NULL,
  created_at VARCHAR(40) NOT NULL,
  updated_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_model_owner ON cp_model_config(owner_id);

CREATE TABLE IF NOT EXISTS cp_model_config_version (
  id VARCHAR(36) PRIMARY KEY,
  config_id VARCHAR(36) NOT NULL,
  owner_id VARCHAR(36) NOT NULL,
  version_no BIGINT NOT NULL,
  config_json TEXT NOT NULL,
  encrypted_key TEXT,
  created_at VARCHAR(40) NOT NULL,
  UNIQUE(config_id, version_no)
);

CREATE TABLE IF NOT EXISTS cp_analysis_consent (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  notice_version VARCHAR(40) NOT NULL,
  consented_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_consent_owner ON cp_analysis_consent(owner_id, notice_version);

CREATE TABLE IF NOT EXISTS cp_direction_catalog_snapshot (
  id VARCHAR(36) PRIMARY KEY,
  catalog_version VARCHAR(40) NOT NULL,
  entries_json TEXT NOT NULL,
  created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS cp_profile_head (
  resume_version_id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  current_confirmed_profile_version_id VARCHAR(36),
  row_version BIGINT NOT NULL,
  updated_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_profile_head_owner ON cp_profile_head(owner_id);

CREATE TABLE IF NOT EXISTS cp_profile_version (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  resume_version_id VARCHAR(36) NOT NULL,
  previous_version_id VARCHAR(36),
  status VARCHAR(24) NOT NULL,
  conclusions_json TEXT NOT NULL,
  preferences_json TEXT NOT NULL,
  unknowns_json TEXT NOT NULL,
  sources_json TEXT NOT NULL,
  confirmed_at VARCHAR(40),
  created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_profile_version_owner ON cp_profile_version(owner_id, resume_version_id, created_at);

CREATE TABLE IF NOT EXISTS cp_analysis_task (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  resume_id VARCHAR(36) NOT NULL,
  resume_version_id VARCHAR(36) NOT NULL,
  task_type VARCHAR(32) NOT NULL,
  status VARCHAR(32) NOT NULL,
  step VARCHAR(40) NOT NULL,
  row_version BIGINT NOT NULL,
  execution_id VARCHAR(36),
  lease_expires_at VARCHAR(40),
  input_profile_version_id VARCHAR(36),
  draft_profile_version_id VARCHAR(36),
  catalog_snapshot_id VARCHAR(36),
  clarification_round_id VARCHAR(36),
  clarification_rounds INTEGER NOT NULL,
  recommendation_id VARCHAR(36),
  failure_code VARCHAR(64),
  safe_message VARCHAR(500),
  retry_of_task_id VARCHAR(36),
  supplement_sources_json TEXT NOT NULL,
  created_at VARCHAR(40) NOT NULL,
  updated_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_analysis_task_owner ON cp_analysis_task(owner_id, created_at);
CREATE INDEX IF NOT EXISTS idx_analysis_task_status ON cp_analysis_task(status, lease_expires_at);

CREATE TABLE IF NOT EXISTS cp_clarification_round (
  id VARCHAR(36) PRIMARY KEY,
  task_id VARCHAR(36) NOT NULL,
  owner_id VARCHAR(36) NOT NULL,
  round_no INTEGER NOT NULL,
  questions_json TEXT NOT NULL,
  answers_json TEXT,
  status VARCHAR(24) NOT NULL,
  created_at VARCHAR(40) NOT NULL,
  answered_at VARCHAR(40)
);
CREATE INDEX IF NOT EXISTS idx_clarification_task ON cp_clarification_round(task_id, round_no);

CREATE TABLE IF NOT EXISTS cp_recommendation (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  task_id VARCHAR(36) NOT NULL,
  profile_version_id VARCHAR(36) NOT NULL,
  catalog_snapshot_id VARCHAR(36) NOT NULL,
  candidates_json TEXT NOT NULL,
  empty_reason VARCHAR(500),
  disclaimer VARCHAR(500) NOT NULL,
  created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_recommendation_owner ON cp_recommendation(owner_id, created_at);

CREATE TABLE IF NOT EXISTS cp_direction_selection (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  profile_version_id VARCHAR(36) NOT NULL,
  catalog_snapshot_id VARCHAR(36) NOT NULL,
  recommendation_id VARCHAR(36),
  decision VARCHAR(24) NOT NULL,
  selected_direction_ids_json TEXT NOT NULL,
  created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_selection_owner ON cp_direction_selection(owner_id, created_at);

CREATE TABLE IF NOT EXISTS cp_task_event (
  event_id VARCHAR(64) PRIMARY KEY,
  task_id VARCHAR(36) NOT NULL,
  execution_id VARCHAR(36) NOT NULL,
  step VARCHAR(40) NOT NULL,
  event_type VARCHAR(40) NOT NULL,
  payload_hash VARCHAR(64) NOT NULL,
  created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_task_event_task ON cp_task_event(task_id);
