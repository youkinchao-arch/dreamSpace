-- Keep historical analyses and publication snapshots intact. Titles are optional even on success.
ALTER TABLE generation_tag_analyses
  ADD COLUMN title varchar(15),
  ADD CONSTRAINT generation_tag_analyses_title_check
    CHECK (title IS NULL OR (status = 'succeeded' AND btrim(title) <> ''));
