-- Database bootstrap for the CTMS platform (spec 001 task T02, ADR-013).
--
-- Creates database "ctms", the four login roles and schema "control", and locks down the defaults.
-- The same script runs in production (by an operator), in local/docker-compose.yml and in tests.
-- It is safe to run again: it creates what is missing and re-applies grants and passwords.
--
-- Run as a superuser connected to the maintenance database, with psql, passing every password as a
-- variable (never edit a password into this file):
--
--   psql -v ON_ERROR_STOP=1 -d postgres \
--        -v cp_migrator_password=... -v cp_app_password=... \
--        -v cp_provisioner_password=... -v dp_app_password=... \
--        -f bootstrap.sql
--
-- Roles (ADR-013):
--   cp_migrator     owns schema control; runs the control-plane Liquibase track at start-up (T05)
--   cp_app          control-plane runtime; table grants are added by Liquibase (T05); no DDL
--   cp_provisioner  creates tenant schemas and tenant roles (spec 002); no access to control
--   dp_app          data-plane runtime; can connect, cannot see control

\set ON_ERROR_STOP on

-- Fail early with a clear message if a password variable is missing.
\if :{?cp_migrator_password}
\else
  DO $$ BEGIN RAISE EXCEPTION 'bootstrap.sql: psql variable cp_migrator_password is required'; END $$;
\endif
\if :{?cp_app_password}
\else
  DO $$ BEGIN RAISE EXCEPTION 'bootstrap.sql: psql variable cp_app_password is required'; END $$;
\endif
\if :{?cp_provisioner_password}
\else
  DO $$ BEGIN RAISE EXCEPTION 'bootstrap.sql: psql variable cp_provisioner_password is required'; END $$;
\endif
\if :{?dp_app_password}
\else
  DO $$ BEGIN RAISE EXCEPTION 'bootstrap.sql: psql variable dp_app_password is required'; END $$;
\endif

-- ---------------------------------------------------------------------------------------------------
-- Roles (cluster-wide)
-- ---------------------------------------------------------------------------------------------------

SELECT format('CREATE ROLE %I', role_name)
FROM unnest(ARRAY['cp_migrator', 'cp_app', 'cp_provisioner', 'dp_app']) AS role_name
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = role_name)
\gexec

-- Attributes are set every run, so a role changed by hand is put back to its intended state.
ALTER ROLE cp_migrator    WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS
  PASSWORD :'cp_migrator_password';
ALTER ROLE cp_app         WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS
  PASSWORD :'cp_app_password';
-- CREATEROLE: spec 002 creates one non-login role per tenant (ADR-009).
ALTER ROLE cp_provisioner WITH LOGIN NOSUPERUSER NOCREATEDB CREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS
  PASSWORD :'cp_provisioner_password';
-- NOINHERIT: the data plane reaches a tenant schema only through SET LOCAL ROLE (ADR-009).
ALTER ROLE dp_app         WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS
  PASSWORD :'dp_app_password';

-- ---------------------------------------------------------------------------------------------------
-- Database
-- ---------------------------------------------------------------------------------------------------

SELECT 'CREATE DATABASE ctms'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'ctms')
\gexec

-- Nobody gets anything by default: no CONNECT, CREATE or TEMPORARY for PUBLIC.
REVOKE ALL ON DATABASE ctms FROM PUBLIC;
GRANT CONNECT ON DATABASE ctms TO cp_migrator, cp_app, cp_provisioner, dp_app;
-- Only the provisioner creates schemas (tenant schemas, spec 002).
REVOKE CREATE ON DATABASE ctms FROM cp_migrator, cp_app, dp_app;
GRANT CREATE ON DATABASE ctms TO cp_provisioner;

\connect ctms

-- ---------------------------------------------------------------------------------------------------
-- Schemas
-- ---------------------------------------------------------------------------------------------------

-- Nobody may use or create objects in public (ADR-001 rule 2, ADR-013).
REVOKE ALL ON SCHEMA public FROM PUBLIC;

CREATE SCHEMA IF NOT EXISTS control AUTHORIZATION cp_migrator;
ALTER SCHEMA control OWNER TO cp_migrator;
REVOKE ALL ON SCHEMA control FROM PUBLIC;
REVOKE ALL ON SCHEMA control FROM cp_provisioner, dp_app;
-- cp_app may look up objects in control; table rights are granted per table by Liquibase (T05).
GRANT USAGE ON SCHEMA control TO cp_app;
