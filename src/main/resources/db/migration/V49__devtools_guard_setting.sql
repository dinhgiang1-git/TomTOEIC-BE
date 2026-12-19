INSERT INTO site_settings (setting_key, value_json)
VALUES ('devtools_guard', '{"enabled":true}')
ON CONFLICT (setting_key) DO NOTHING;
