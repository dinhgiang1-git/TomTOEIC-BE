UPDATE site_settings
SET value_json = '{"enabled":true,"density":"gentle","style":"dots"}',
    updated_at = CURRENT_TIMESTAMP
WHERE setting_key = 'winter_snow'
  AND updated_by IS NULL;
