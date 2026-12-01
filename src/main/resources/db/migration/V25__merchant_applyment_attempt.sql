-- 每次提交先占用本厂申请；这里只保存原号、幂等摘要、租约和回执，不保存请求正文。
CREATE TABLE merchant_applyment_attempt (
  id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  factory_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  out_request_no VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  state VARCHAR(16) NOT NULL,
  lease_until DATETIME(3) NOT NULL,
  created_at DATETIME(3) NOT NULL,
  UNIQUE KEY uk_merchant_attempt_request (factory_id,request_key),
  KEY ix_merchant_attempt_factory (factory_id,created_at),
  CONSTRAINT ck_merchant_attempt_state CHECK (state IN ('sending','accepted','invalid','superseded')),
  CONSTRAINT fk_merchant_attempt_factory FOREIGN KEY(factory_id) REFERENCES factory_profile(id)
) ENGINE=InnoDB;
