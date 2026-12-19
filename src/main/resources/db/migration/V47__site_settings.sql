CREATE TABLE IF NOT EXISTS site_settings (
    setting_key varchar(64) PRIMARY KEY,
    value_json text NOT NULL,
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by varchar(36)
);

INSERT INTO site_settings (setting_key, value_json)
VALUES ('winter_snow', '{"enabled":true,"density":"gentle","style":"mixed"}')
ON CONFLICT (setting_key) DO NOTHING;
