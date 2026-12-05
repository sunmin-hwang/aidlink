-- Preserve each checked version even when a candidate is checked again.
-- Earlier observations remain null rather than inventing historical content.
ALTER TABLE policy_link_discovery_event ADD COLUMN evidence JSONB;
ALTER TABLE policy_link_discovery_event ADD COLUMN actor TEXT;
CREATE INDEX idx_discovery_event_run ON policy_link_discovery_event(run_id,id);
