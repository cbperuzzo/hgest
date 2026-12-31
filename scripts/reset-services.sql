\set ON_ERROR_STOP on

BEGIN;

DROP TABLE IF EXISTS shift_schedule;

TRUNCATE service_completion_request, shift_photo, task_assignment, service_assignment, task, shift, service;

ALTER TABLE service
    DROP COLUMN IF EXISTS os,
    DROP COLUMN IF EXISTS title,
    DROP COLUMN IF EXISTS description,
    DROP COLUMN IF EXISTS client_name,
    DROP COLUMN IF EXISTS client_id,
    DROP COLUMN IF EXISTS client_address_id,
    DROP COLUMN IF EXISTS address,
    DROP COLUMN IF EXISTS address_street,
    DROP COLUMN IF EXISTS address_number,
    DROP COLUMN IF EXISTS address_complement,
    DROP COLUMN IF EXISTS address_neighborhood,
    DROP COLUMN IF EXISTS address_city,
    DROP COLUMN IF EXISTS expected_start_date,
    DROP COLUMN IF EXISTS expected_start_time,
    DROP COLUMN IF EXISTS expected_end_date,
    DROP COLUMN IF EXISTS expected_end_time;

COMMIT;
