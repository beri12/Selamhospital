-- The doctor's clinical question from the order, which the radiologist reports against.
-- Orders that arrived before this column have none.
ALTER TABLE imaging_exams ADD COLUMN clinical_question VARCHAR(500);
