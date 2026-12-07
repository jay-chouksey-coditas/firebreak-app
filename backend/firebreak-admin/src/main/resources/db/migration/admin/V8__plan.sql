-- Subscription reference and ordering for billing sync (ADM-T12). Plan and purchased seats are written only by
-- SubscriptionSync (decision A1); these two columns let it ignore a late, older provider update (gap G-23).
ALTER TABLE organisation ADD COLUMN subscription_ref VARCHAR(255);
ALTER TABLE organisation ADD COLUMN last_applied_effective_at TIMESTAMP WITH TIME ZONE;
