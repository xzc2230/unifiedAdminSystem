-- Run on the writable application database before starting the updated backend.
CREATE TABLE IF NOT EXISTS pkg_store_delist_mail (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    store_status_id BIGINT NOT NULL,
    package_code VARCHAR(255) NULL,
    subject VARCHAR(100) NOT NULL,
    store_url TEXT NULL,
    fail_email VARCHAR(255) NULL,
    attempts INT UNSIGNED NOT NULL DEFAULT 0,
    next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    claim_token CHAR(36) NULL,
    claim_until DATETIME NULL,
    sent_at DATETIME NULL,
    KEY idx_pkg_store_delist_mail_due (sent_at, next_attempt_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

START TRANSACTION;

-- A different, previously populated Apple ID points to a different listing.
UPDATE pkg_store_status s
JOIN pkg_app_manager a ON a.package_code = s.package_code AND a.platform = s.platform
SET s.status = 0, s.product_status = NULL, s.success_date = NULL,
    s.fail_date = NULL, s.fail_reason = NULL
WHERE a.platform = 'ios' AND NULLIF(TRIM(a.package_code), '') IS NOT NULL
  AND TRIM(a.apple_app_id) REGEXP '^[0-9]+$'
  AND NULLIF(TRIM(s.apple_app_id), '') IS NOT NULL
  AND s.apple_app_id <> TRIM(a.apple_app_id);

-- IDs are text. Fill or correct the matching iOS row and rebuild its store URL.
UPDATE pkg_store_status s
JOIN pkg_app_manager a ON a.package_code = s.package_code AND a.platform = s.platform
SET s.apple_app_id = TRIM(a.apple_app_id),
    s.store_region = CASE
        WHEN TRIM(a.store_region) REGEXP '^[A-Za-z]{2}$' THEN LOWER(TRIM(a.store_region))
        WHEN TRIM(s.store_region) REGEXP '^[A-Za-z]{2}$' THEN LOWER(TRIM(s.store_region))
        ELSE 'us'
    END,
    s.store_url = CONCAT('https://apps.apple.com/', CASE
        WHEN TRIM(a.store_region) REGEXP '^[A-Za-z]{2}$' THEN LOWER(TRIM(a.store_region))
        WHEN TRIM(s.store_region) REGEXP '^[A-Za-z]{2}$' THEN LOWER(TRIM(s.store_region))
        ELSE 'us'
    END, '/app/id', TRIM(a.apple_app_id))
WHERE a.platform = 'ios' AND NULLIF(TRIM(a.package_code), '') IS NOT NULL
  AND TRIM(a.apple_app_id) REGEXP '^[0-9]+$'
  AND (s.apple_app_id IS NULL OR s.apple_app_id <> TRIM(a.apple_app_id)
       OR NULLIF(TRIM(s.store_region), '') IS NULL OR NULLIF(TRIM(s.store_url), '') IS NULL);

-- Older Google Play probes could mark a temporary 5xx as a delisting.
-- Restore the pre-probe state so the new job can check the listing again.
UPDATE pkg_store_status
SET status = 1, fail_date = NULL, fail_reason = NULL, product_status = NULL
WHERE (platform = 'android' OR NULLIF(TRIM(platform), '') IS NULL) AND status = 2
  AND fail_reason REGEXP '^HTTP 5[0-9]{2}([[:space:]]|$)';

COMMIT;
