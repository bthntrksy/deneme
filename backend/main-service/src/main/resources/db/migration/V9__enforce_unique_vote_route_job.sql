-- =============================================
-- ONE ROUTE GENERATION JOB PER VOTE
-- =============================================

CREATE UNIQUE INDEX uk_route_job_source_vote
    ON route_generation_jobs (source_vote_id)
    WHERE source_vote_id IS NOT NULL;