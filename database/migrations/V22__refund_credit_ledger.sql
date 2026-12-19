-- A completed internal refund is an auditable credit grant. Cash movement remains external.
ALTER TABLE credit_grants
  DROP CONSTRAINT credit_grants_source_check,
  ADD CONSTRAINT credit_grants_source_check
    CHECK (source IN ('subscription','admin_recharge','refund'));
