-- The facility's time zone, from the same events. Rows kept before this
-- column existed stay empty until the facility's next event fills them.
ALTER TABLE facility_reference ADD COLUMN time_zone VARCHAR(60);
