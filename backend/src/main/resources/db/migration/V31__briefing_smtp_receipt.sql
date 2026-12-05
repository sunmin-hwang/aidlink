-- RFC Message-ID is a correlation key, not a provider delivery confirmation.
-- Existing SENT/UNKNOWN history remains unchanged and is never requeued.
ALTER TABLE personal_briefing_email_delivery ADD COLUMN smtp_message_id TEXT;
