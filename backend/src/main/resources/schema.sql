CREATE TABLE IF NOT EXISTS cp_user (
  id VARCHAR(36) PRIMARY KEY, username VARCHAR(64) NOT NULL UNIQUE,
  password_hash VARCHAR(255) NOT NULL, created_at VARCHAR(40) NOT NULL
);
CREATE TABLE IF NOT EXISTS cp_resume (
  id VARCHAR(36) PRIMARY KEY, owner_id VARCHAR(36) NOT NULL,
  current_version_id VARCHAR(36), row_version BIGINT NOT NULL, deleted BOOLEAN NOT NULL,
  created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_resume_owner ON cp_resume(owner_id);
CREATE TABLE IF NOT EXISTS cp_resume_version (
  id VARCHAR(36) PRIMARY KEY, resume_id VARCHAR(36) NOT NULL,
  version_no INTEGER NOT NULL, content_json TEXT NOT NULL, sources_json TEXT NOT NULL,
  created_at VARCHAR(40) NOT NULL, UNIQUE(resume_id,version_no)
);
CREATE TABLE IF NOT EXISTS cp_idempotency (
  owner_id VARCHAR(36) NOT NULL, operation VARCHAR(140) NOT NULL, request_key VARCHAR(128) NOT NULL,
  request_hash VARCHAR(64) NOT NULL, result_id VARCHAR(36), status VARCHAR(24) NOT NULL,
  PRIMARY KEY(owner_id,operation,request_key)
);
CREATE TABLE IF NOT EXISTS cp_deletion (
  id VARCHAR(36) PRIMARY KEY, owner_id VARCHAR(36) NOT NULL, resume_id VARCHAR(36) NOT NULL,
  status VARCHAR(24) NOT NULL, created_at VARCHAR(40) NOT NULL
);
CREATE TABLE IF NOT EXISTS cp_resume_import (
  id VARCHAR(36) PRIMARY KEY, owner_id VARCHAR(36) NOT NULL, resume_id VARCHAR(36),
  status VARCHAR(24) NOT NULL, row_version BIGINT NOT NULL, deleted BOOLEAN NOT NULL,
  file_bytes BINARY LARGE OBJECT, content_json TEXT, sources_json TEXT, field_sources_json TEXT,
  safe_message VARCHAR(500), execution_id VARCHAR(36), deadline VARCHAR(40),
  confirmed_version_id VARCHAR(36), created_at VARCHAR(40) NOT NULL, expires_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_import_owner ON cp_resume_import(owner_id,created_at);
CREATE INDEX IF NOT EXISTS idx_import_status ON cp_resume_import(status,deleted);
CREATE TABLE IF NOT EXISTS cp_model_config (
  id VARCHAR(36) PRIMARY KEY, owner_id VARCHAR(36) NOT NULL, name VARCHAR(80) NOT NULL,
  provider VARCHAR(40) NOT NULL, base_url VARCHAR(500) NOT NULL, model_name VARCHAR(100) NOT NULL,
  timeout_seconds INTEGER NOT NULL, max_retries INTEGER NOT NULL, enabled BOOLEAN NOT NULL,
  encrypted_key TEXT, row_version BIGINT NOT NULL, created_at VARCHAR(40) NOT NULL, updated_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_model_owner ON cp_model_config(owner_id);
CREATE TABLE IF NOT EXISTS cp_model_config_version (
  id VARCHAR(36) PRIMARY KEY, config_id VARCHAR(36) NOT NULL, owner_id VARCHAR(36) NOT NULL,
  version_no BIGINT NOT NULL, config_json TEXT NOT NULL, encrypted_key TEXT,
  created_at VARCHAR(40) NOT NULL, UNIQUE(config_id,version_no)
);
