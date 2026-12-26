-- The link to the PACS: the worklist entry the scanner reads, and the study
-- the images arrived in. Images themselves stay in the PACS.
ALTER TABLE imaging_exams ADD COLUMN pacs_patient_id VARCHAR(64);
ALTER TABLE imaging_exams ADD COLUMN station_aet VARCHAR(16);
ALTER TABLE imaging_exams ADD COLUMN worklist_id VARCHAR(64);
ALTER TABLE imaging_exams ADD COLUMN worklist_status VARCHAR(10);
ALTER TABLE imaging_exams ADD COLUMN worklist_error VARCHAR(500);
ALTER TABLE imaging_exams ADD COLUMN image_issue VARCHAR(500);
ALTER TABLE imaging_exams ADD COLUMN images_checked_at TIMESTAMPTZ;
ALTER TABLE imaging_exams ADD CONSTRAINT chk_exam_worklist_status
    CHECK (worklist_status IN ('SENT', 'FAILED', 'REMOVED'));
ALTER TABLE imaging_exams ADD CONSTRAINT chk_exam_study_patient
    CHECK (study_instance_uid IS NULL OR pacs_patient_id IS NOT NULL);
