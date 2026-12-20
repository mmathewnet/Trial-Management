--liquibase formatted sql

-- Spec 003 authentication: Keycloak realms, task T02 (plan 003 section 4). Runs as cp_migrator.

--changeset cip:003-tenant-identity
--comment: Identity state of each tenant: realm template version, first admin, invite. The realm name is control.tenants.realm_name.
CREATE TABLE control.tenant_identity (
  tenant_id              uuid         PRIMARY KEY REFERENCES control.tenants (id),
  realm_template_version int          NOT NULL,
  first_admin_user_id    uuid,
  invite_sent_at         timestamptz,
  created_at             timestamptz  NOT NULL,
  updated_at             timestamptz  NOT NULL,
  CONSTRAINT tenant_identity_template_chk CHECK (realm_template_version >= 1)
);
--rollback DROP TABLE control.tenant_identity;

--changeset cip:003-grants-cp-app
--comment: Least privilege for the runtime role: no DELETE, no DDL.
GRANT SELECT, INSERT, UPDATE ON control.tenant_identity TO cp_app;
--rollback REVOKE ALL ON control.tenant_identity FROM cp_app;
