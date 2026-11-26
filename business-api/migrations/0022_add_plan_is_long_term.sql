ALTER TABLE study_plans
    ADD COLUMN is_long_term TINYINT(1) NOT NULL DEFAULT 0 AFTER source;
