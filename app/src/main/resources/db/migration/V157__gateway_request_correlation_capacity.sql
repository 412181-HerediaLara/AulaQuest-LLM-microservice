-- Align durable correlation with the existing HTTP limit; never truncate request identity.
ALTER TABLE llm.ai_call_log ALTER COLUMN request_id TYPE VARCHAR(200);
ALTER TABLE llm.gateway_economic_operations ALTER COLUMN request_id TYPE VARCHAR(200);
