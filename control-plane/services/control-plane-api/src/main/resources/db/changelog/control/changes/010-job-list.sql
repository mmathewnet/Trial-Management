--liquibase formatted sql

-- Spec 010 Platform Admin Console and API, task T02 (plan 010 D7). Runs as cp_migrator.

--changeset cip:010-jobs-created-idx
--comment: Job list newest first with keyset paging: ORDER BY created_at DESC, id DESC.
CREATE INDEX jobs_created_idx ON control.jobs (created_at DESC, id DESC);
--rollback DROP INDEX control.jobs_created_idx;
