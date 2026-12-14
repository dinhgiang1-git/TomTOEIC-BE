-- Hide superseded catalog entries without deleting old video/cue/progress/reward identity.
ALTER TABLE listening.videos ADD COLUMN catalog_active boolean NOT NULL DEFAULT true;
CREATE INDEX listening_video_catalog_idx ON listening.videos(catalog_active,channel,level,slug);
