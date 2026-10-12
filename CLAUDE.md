# Trial Management System 
1. Product Overview
1.1 Product

This project is a cloud-native, multi-tenant Software-as-a-Service (SaaS) Clinical Trial Management System (CTMS).

The platform is intended to support organizations involved in clinical research, including:
Sponsors
Contract Research Organizations (CROs)
Clinical research teams
Study managers
Site managers
Investigators and site personnel
Monitors / CRAs
Other authorized clinical-trial users

The system will provide capabilities for managing clinical trials/studies, sites, subjects, users, milestones, visits, tasks, documents, monitoring activities, workflows, reporting, and operational data.

The platform must be designed for:

Multi-tenancy
Strong tenant isolation
Security and privacy
Regulatory compliance
Auditability
Scalability
High availability
Maintainability
Extensibility
API-first integration
Enterprise deployment requirements
1.2 Product Principles

The system must treat clinical-trial data as highly sensitive enterprise data.

All features must be designed with:

Security by default
Tenant isolation by default
Least privilege
Complete auditability
Explicit authorization
Data integrity
Traceability
Backward compatibility
Automated testing
Operational observability

No feature should bypass these principles for convenience.
2. Architecture Overview
2.1 Architectural Style

The system should use a modular cloud-native architecture.

The initial implementation should favor a modular monolith or well-defined service-oriented architecture rather than prematurely creating a large number of microservices.

Business capabilities must be separated into independently maintainable modules.

The architecture should allow selected modules to evolve into independently deployable services when scale, ownership, reliability, or domain boundaries justify doing so.
High-Level Architecture
                        ┌──────────────────────────┐
                        │        Users / Apps      │
                        │ Web / Mobile / External  │
                        └────────────┬─────────────┘
                                     │
                                     ▼
                        ┌──────────────────────────┐
                        │      API / Gateway       │
                        │ Auth / Rate Limit / WAF  │
                        └────────────┬─────────────┘
                                     │
                 ┌───────────────────┴──────────────────┐
                 │                                      │
                 ▼                                      ▼
        ┌─────────────────┐                    ┌─────────────────┐
        │   CONTROL PLANE │                    │    DATA PLANE   │
        │                 │                    │                 │
        │ Tenant Mgmt     │                    │ Clinical Data   │
        │ Subscription    │                    │ Study Mgmt      │
        │ Identity        │                    │ Sites           │
        │ Provisioning    │                    │ Subjects        │
        │ Configuration   │                    │ Visits          │
        │ Platform Admin  │                    │ Tasks           │
        └────────┬────────┘                    │ Documents       │
                 │                             │ Workflows       │
                 │                             │ Reporting       │
                 │                             └────────┬────────┘
                 │                                      │
                 ▼                                      ▼
        ┌─────────────────┐                    ┌─────────────────┐
        │ Control Plane DB│                    │ Tenant Data DB  │
        └─────────────────┘                    └─────────────────┘

                         ┌──────────────────────┐
                         │ Shared Infrastructure│
                         │ Event Bus            │
                         │ Object Storage       │
                         │ Cache                │
                         │ Search               │
                         │ Observability        │
                         └──────────────────────┘


2.2 Domain-Oriented Design

Business functionality should be organized around business domains rather than technical layers alone.

Potential domains include:

Identity & Access
Tenant Management
Study Management
Protocol Management
Site Management
Investigator Management
Subject Management
Visit Management
Monitoring
Task Management
Workflow Management
Document Management
Issue Management
Notification
Reporting & Analytics
Audit
Integration
Administration

Each domain should have:

Clear ownership
Explicit APIs
Explicit domain models
Explicit authorization rules
Independent tests
Independent documentation

Avoid creating a shared "god service" containing unrelated business logic.

3. Control Plane / Data Plane Boundary

The Control Plane and Data Plane must have a clear architectural boundary.

3.1 Control Plane

The Control Plane manages the SaaS platform itself.

Typical responsibilities:

Tenant registration
Tenant provisioning
Tenant lifecycle
Subscription/plan management
Platform configuration
Tenant configuration metadata
Identity federation configuration
Authentication configuration
User provisioning metadata
Feature flags
Entitlements
Platform administrators
Tenant administrators
Environment configuration
Tenant database/resource mapping
Platform-level audit events
System health/configuration metadata

The Control Plane must NOT become the primary repository for clinical trial business data.

3.2 Data Plane

The Data Plane manages tenant-specific business and clinical data.

Examples:

Studies
Protocols
Sites
Investigators
Subjects
Visits
Monitoring activities
Tasks
Documents
Clinical operational data
Study-specific configuration
Tenant-specific audit records
Tenant reports

The Data Plane must enforce tenant isolation on every request.

3.3 Boundary Rules

The following rules are mandatory:

Control Plane owns tenant lifecycle.
Data Plane owns tenant business data.
Control Plane must not directly modify clinical business records.
Data Plane must not directly modify Control Plane metadata.
Communication across the boundary must use explicit APIs/events.
Tenant identity must be propagated securely between planes.
Tenant context must never be accepted solely from client-controlled request parameters.
Authorization must be evaluated before accessing tenant data.
Tenant provisioning must be idempotent.
Tenant deprovisioning must have explicit lifecycle states.
Cross-tenant data access is prohibited unless explicitly implemented as a platform-level operation with appropriate authorization and audit logging.
4. Technology Stack

The technology stack should prioritize maintainability, enterprise support, security, ecosystem maturity, and developer productivity.

The exact versions should be maintained in repository configuration rather than hard-coded in this document.

4.1 Frontend

Preferred:

React
TypeScript
Modern component-based architecture
API-driven frontend
Strong client-side validation
Role-aware UI
Accessibility support

The frontend must never be considered a security boundary.

All authorization must also be enforced server-side.

4.2 Backend

Preferred:

Java / Spring Boot (preferred) ,typscript/python,fast api

The final backend technology must be standardized across the product unless there is a documented architectural reason for introducing another runtime.

Backend services should follow:

API
 ↓
Application Service
 ↓
Domain
 ↓
Infrastructure

Business logic must not be placed directly inside controllers.
4.3 Database

primary relational database:
PostgreSQL
The database design must support the selected tenancy strategy.
Shared Database 
└── Schema per Tenant
4.4 Cache

Preferred: Redis

Use caching only where there is a clear performance or scalability requirement.

Do not use cache as the authoritative source of business data.
4.5 Object Storage
Object storage must enforce tenant-aware access controls.
4.6 Messaging

Use an asynchronous messaging/event platform where appropriate.

Examples:

Kafka
4.7 API

Preferred:

REST APIs for primary transactional APIs
OpenAPI specification
JSON payloads
Versioned APIs where compatibility requires it

API contracts must be documented.
4.8 Infrastructure

The application should be designed for cloud deployment.

Infrastructure should be managed using Infrastructure as Code.

Examples:

Terraform
Kubernetes where justified
Docker
CI/CD pipelines

Cloud-specific implementations should be isolated from domain logic.
5. Engineering Principles
5.1 Maintainability

Code must be easy for another engineer to understand and modify.

Prefer:

Simple designs
Clear naming
Small modules
Explicit dependencies
Strong typing
Automated tests
Well-defined interfaces

Avoid:

Clever abstractions
Premature optimization
Hidden global state
Large classes
Large functions
Circular dependencies
.2 Separation of Concerns

Separate:

Presentation
Application
Domain
Infrastructure
Persistence
Integration

Do not mix database access, business rules, authorization, and HTTP handling in the same component.

5.3 Domain Logic

Business rules must live in domain/application services rather than controllers or UI components.

Example:

Controller
    ↓
Application Service
    ↓
Domain Service
    ↓
Repository
5.4 Configuration

Never hard-code:

Credentials
Secrets
API keys
Database passwords
Environment-specific URLs
Tenant identifiers
Encryption keys

Use environment configuration or a secure secret-management system.

5.5 API Design

APIs must:

Validate input
Authenticate requests
Authorize access
Validate tenant context
Return consistent errors
Support correlation IDs
Produce audit events where required
5.6 Error Handling

Errors must be:

Structured
Consistent
Actionable
Logged appropriately

Never expose:

Stack traces
Database errors
Internal implementation details
Secrets
Sensitive clinical data

to clients.

5.7 Observability

The system must provide:

Structured logs
Metrics
Distributed tracing
Correlation IDs
Health checks
Audit logging
Security event logging

Every request should be traceable across relevant services.

6. Security Rules

Security is a mandatory architectural requirement.

6.1 Authentication

All protected APIs require authentication.

Support enterprise identity mechanisms where required, including:

OAuth 2.0
OpenID Connect
SAML
Enterprise SSO

Authentication must be centralized.

6.2 Authorization

Use:

RBAC
ABAC where required
Resource-level authorization

Authorization must consider:

User
Tenant
Role
Permission
Resource
Action
Context

Never assume that authentication implies authorization.

6.3 Least Privilege

Users, services, databases, and infrastructure components must receive only the permissions they require.

6.4 Secrets

Never commit secrets to source control.

Never place secrets in:

Git
Source code
Docker images
Logs
Error messages
Frontend bundles
6.5 Encryption

Sensitive data must be encrypted:

In transit
At rest

Use managed key-management services where available.

6.6 Audit

Security-sensitive and clinically relevant actions must be auditable.

Examples:

Login
Logout
Permission changes
User creation
User deactivation
Study creation
Study modification
Subject-related actions
Document access
Data exports
Configuration changes
Administrative operations

Audit records should capture, where appropriate:

Who
What
When
Tenant
Resource
Action
Outcome
Source
Correlation ID

Audit records must be tamper-resistant.

6.7 Sensitive Data

Clinical and personally identifiable information must be treated as sensitive.

Do not log sensitive information unless explicitly required.

Avoid logging:

Subject identifiers
Personally identifiable information
Clinical information
Authentication credentials
Tokens
Secrets

Use masking/redaction where necessary.

Yes. Since you have decided on **schema-per-tenant** isolation, Section 7 should be rewritten to make the database schema the **primary tenant isolation boundary**, rather than using `tenant_id` on every business table.

I would also remove the earlier requirement that every tenant-scoped entity must contain `tenant_id`. The tenant identity should instead be established through the **database/schema context**.

### Replacement Section 7

# 7. Multi-Tenancy Rules

Multi-tenancy is a fundamental architectural concern.

The platform uses a **schema-per-tenant tenancy model**.

Each tenant is assigned a dedicated database schema within the Data Plane database. Tenant business and clinical data must reside exclusively within that tenant's schema.

The database schema is the **primary technical boundary for tenant data isolation**.

---

## 7.1 Tenancy Model

The Data Plane database follows this structure:

```text
PostgreSQL Database
│
├── tenant_acme
│   ├── study
│   ├── protocol
│   ├── site
│   ├── investigator
│   ├── subject
│   ├── visit
│   ├── monitoring
│   ├── task
│   ├── document
│   ├── audit
│   └── ...
│
├── tenant_xyz
│   ├── study
│   ├── protocol
│   ├── site
│   ├── investigator
│   ├── subject
│   ├── visit
│   ├── monitoring
│   ├── task
│   ├── document
│   ├── audit
│   └── ...
│
└── ...
```

Each tenant schema must contain the same logical database model unless a documented architectural decision explicitly permits tenant-specific schema extensions.

Example:

```text
tenant_001.study
tenant_001.site
tenant_001.subject

tenant_002.study
tenant_002.site
tenant_002.subject
```

The application must never treat `tenant_001` and `tenant_002` as application-level partitions of the same tables. They are separate database schemas and represent separate tenant data boundaries.

---

## 7.2 Control Plane Tenant Registry

The Control Plane maintains the authoritative tenant registry.

Example:

```text
control_plane.tenant
-----------------------------
tenant_id
tenant_code
tenant_name
schema_name
status
region
created_at
updated_at
```

The Control Plane is responsible for mapping:

```text
Tenant
   ↓
Tenant ID
   ↓
Tenant Schema
   ↓
Data Plane Database
```

The `schema_name` is infrastructure metadata and must not be supplied directly by an untrusted client.

---

## 7.3 Tenant Resolution

Every tenant-scoped request must establish tenant context before accessing the Data Plane.

The expected flow is:

```text
Request
   ↓
Authentication
   ↓
Identify User
   ↓
Resolve Tenant
   ↓
Validate User's Tenant Membership
   ↓
Load Tenant Metadata
   ↓
Resolve Tenant Schema
   ↓
Set Database Tenant Context
   ↓
Authorization
   ↓
Business Operation
   ↓
Tenant Schema
```

Tenant resolution must be performed by trusted server-side logic.

The application must never blindly construct a schema name from:

* HTTP headers
* URL parameters
* Request body
* JWT claims without server-side validation
* User-provided input

---

## 7.4 Database Schema Selection

The application must explicitly establish the tenant schema before executing tenant-scoped database operations.

For PostgreSQL, the preferred mechanism should use a controlled database session/schema context such as:

```sql
SET search_path TO tenant_001, public;
```

or an equivalent safe mechanism provided by the database access framework.

The schema name must always be obtained from trusted tenant metadata.

Never construct SQL using raw user-provided schema names.

Bad:

```text
schema = request.get("tenant")
SET search_path TO {schema}
```

Preferred:

```text
authenticatedTenant
       ↓
Control Plane tenant registry
       ↓
trusted schema_name
       ↓
validated schema identifier
       ↓
database connection/session
```

---

## 7.5 No Cross-Tenant Data Access by Default

A normal tenant application request must operate against exactly one tenant schema.

For example:

```text
Tenant A request
      ↓
tenant_a schema
      ↓
Tenant A data only
```

It must never access:

```text
tenant_b
tenant_c
tenant_d
```

during the same tenant-scoped operation unless the operation is explicitly designed as a privileged platform-level operation.

---

## 7.6 Cross-Tenant Operations

Cross-tenant operations are exceptional and must not be implemented as normal tenant business operations.

Examples of potentially legitimate platform-level operations:

* Platform-level reporting
* Tenant usage metrics
* System administration
* Tenant provisioning
* Tenant lifecycle management
* Platform monitoring

Such operations must:

1. Use an explicitly authorized platform service or administrative context.
2. Explicitly identify the target tenant(s).
3. Establish the appropriate tenant schema context for each operation.
4. Never rely on the caller's ability to arbitrarily specify a schema.
5. Be audited.
6. Have dedicated automated security tests.
7. Prevent accidental mixing of data from multiple tenants.

Where possible, process tenants independently rather than executing unrestricted cross-schema queries.

---

## 7.7 Tenant Schema Naming

Tenant schemas must follow a controlled naming convention.

Example:

```text
tenant_<internal_tenant_id>
```

Example:

```text
tenant_10001
tenant_10002
tenant_10003
```

Do not use tenant names directly as schema names.

Avoid:

```text
acme_clinical_trials
johns_hospital
my-company
```

Reasons include:

* Tenant names can change.
* Tenant names may contain invalid database characters.
* Tenant names may contain sensitive information.
* Tenant names can create SQL injection risks if improperly handled.
* Internal identifiers provide more stable schema names.

Schema names must be generated by trusted provisioning logic.

---

## 7.8 Tenant Provisioning

Tenant provisioning must be automated and idempotent.

The provisioning workflow should be:

```text
Create Tenant
     ↓
Create Tenant Metadata
     ↓
Generate Tenant Schema Name
     ↓
Create Tenant Schema
     ↓
Apply Database Migrations
     ↓
Create Required Database Objects
     ↓
Apply Grants / Permissions
     ↓
Validate Schema
     ↓
Mark Tenant ACTIVE
```

A tenant must not become `ACTIVE` until its schema has been successfully provisioned and validated.

Provisioning must be safe to retry.

---

## 7.9 Tenant Schema Migration

All tenant schemas must remain compatible with the application's expected database version.

Database migrations must support:

```text
Existing Tenant Schemas
        ↓
Migration
        ↓
New Tenant Schema Version
```

When a database migration is introduced:

1. Determine whether every tenant schema is affected.
2. Create a migration script.
3. Test against representative tenant schemas.
4. Execute the migration safely.
5. Record migration status.
6. Detect failed tenant migrations.
7. Support retry/recovery.
8. Do not allow application code to assume a schema has migrated when it has not.

The migration framework must be capable of tracking schema migration state per tenant.

---

## 7.10 Tenant Schema Version

Each tenant schema should have a mechanism to determine its database version.

Example:

```text
tenant_001
    schema_version = 42

tenant_002
    schema_version = 42

tenant_003
    schema_version = 41
```

The platform must be able to identify tenants whose schema version differs from the application-required version.

---

## 7.11 Database Permissions

Database permissions must follow least privilege.

The application database user must not have unrestricted access to arbitrary database objects unless required.

Where practical:

```text
Control Plane DB User
    ↓
Control Plane schemas only

Data Plane Application User
    ↓
Authorized tenant schemas

Migration User
    ↓
Schema creation / alteration privileges
```

Application runtime credentials and migration/administrative credentials should be separated where practical.

---

## 7.12 Tenant Schema Security

The application must treat the schema boundary as a critical security boundary.

The following are prohibited:

* Dynamic SQL using untrusted schema names
* Arbitrary `search_path` values from clients
* Client-controlled schema selection
* Direct database access from frontend applications
* Cross-tenant joins in normal application transactions
* Queries that intentionally scan all tenant schemas
* Shared clinical tables containing data from multiple tenants
* Using tenant names as raw database identifiers

---

## 7.13 Database Connection Management

Tenant schema context must not leak between requests.

This is particularly important when using:

* Connection pools
* Persistent database sessions
* Async processing
* Background workers
* Thread pools
* Reactive database clients

Example failure scenario:

```text
Request A
Tenant A
   ↓
Connection 15
   ↓
search_path = tenant_a

Connection returned to pool

Request B
Tenant B
   ↓
Connection 15
   ↓
MUST NOT continue using tenant_a
```

Every database connection used for tenant operations must have its tenant schema context explicitly established or safely reset before use.

Tests must verify that tenant context cannot leak between requests.

---

## 7.14 Transactions

A tenant-scoped transaction must operate against a single tenant schema.

The application must not switch tenant schemas inside a normal business transaction.

Bad:

```text
Transaction
 ├── tenant_a.study
 └── tenant_b.study
```

Preferred:

```text
Transaction
 └── tenant_a
      ├── study
      ├── site
      └── subject
```

Cross-tenant operations must use an explicitly designed platform-level workflow.

---

## 7.15 Caching

Tenant identity must always be included in cache keys.

Bad:

```text
study:123
site:456
subject:789
```

Preferred:

```text
tenant:10001:study:123
tenant:10001:site:456
tenant:10001:subject:789
```

Cached objects must never be returned across tenant boundaries.

Cache invalidation must also include tenant context.

---

## 7.16 Events and Messaging

Events generated from tenant data must include tenant identity.

Example:

```json
{
  "eventType": "StudyCreated",
  "eventVersion": 1,
  "tenantId": "10001",
  "studyId": "study-123",
  "occurredAt": "2026-10-03T10:00:00Z"
}
```

The `tenantId` identifies the business tenant.

Consumers must resolve the appropriate tenant context before accessing tenant data.

A consumer must never assume that the database schema from a previous message/request is still valid.

---

## 7.17 Background Jobs

Background workers must explicitly carry tenant context.

Example:

```text
Job
 ├── tenantId
 ├── entityId
 └── operation
```

Worker flow:

```text
Receive Job
    ↓
Validate tenantId
    ↓
Resolve tenant schema
    ↓
Establish schema context
    ↓
Execute operation
    ↓
Clear/reset tenant context
```

A background worker must never rely on process-global tenant state.

---

## 7.18 Object Storage

Object storage must maintain tenant isolation independently of the database schema.

Recommended structure:

```text
/{tenantId}/{studyId}/documents/{documentId}
```

or an equivalent controlled hierarchy.

Object access must be authorized based on the authenticated tenant and resource permissions.

Database schema isolation alone does not provide object-storage isolation.

---

## 7.19 Audit Data

Tenant-specific audit records should reside inside the tenant schema.

Example:

```text
tenant_001.audit_event
tenant_002.audit_event
tenant_003.audit_event
```

Platform-level audit events relating to tenant lifecycle or platform administration should reside in the Control Plane.

Example:

```text
control_plane.tenant_audit_event
```

This maintains the Control Plane/Data Plane boundary.

---

## 7.20 Tenant Data Backup and Restore

Tenant schemas must be independently identifiable for backup, restore, and recovery operations where technically feasible.

The architecture should support:

* Tenant-level backup identification
* Tenant-level restore
* Disaster recovery
* Data export
* Tenant offboarding
* Retention policies

A restore operation for Tenant A must never overwrite or modify Tenant B data.

---

## 7.21 Tenant Offboarding

Tenant deletion/deactivation must be a controlled lifecycle process.

Example:

```text
ACTIVE
  ↓
SUSPENDED
  ↓
DEACTIVATION_REQUESTED
  ↓
DATA_RETENTION
  ↓
ARCHIVED
  ↓
DELETED
```

Actual deletion must be subject to applicable retention requirements and organizational policies.

Tenant schema deletion must never be performed directly from an ordinary application request.

---

## 7.22 Multi-Tenancy Testing

Automated tests must verify schema-level isolation.

Mandatory scenarios include:

```text
Tenant A
    ↓
tenant_a schema
    ↓
Can read/write Tenant A data
    ✓

Tenant A
    ↓
tenant_b schema
    ↓
Must be denied
    ✗
```

Tests must include:

* Incorrect schema selection
* Missing tenant context
* Invalid tenant context
* Cross-tenant resource access
* Connection-pool tenant leakage
* Background-job tenant leakage
* Cache tenant leakage
* Event tenant-context errors
* Unauthorized platform access
* Tenant provisioning failures
* Tenant migration failures

---

## 7.23 Tenant Isolation Principle

The fundamental rule is:

> **A tenant-scoped request must have exactly one trusted tenant context, and all tenant business-data access must occur within that tenant's dedicated database schema.**

The application must never rely solely on application-level filtering to enforce tenant isolation.

The database schema boundary is the primary tenant data isolation mechanism, while authentication, authorization, application controls, database permissions, logging, testing, and operational controls provide defense in depth.


8. Testing Requirements

Testing is mandatory for all production functionality.

8.1 Unit Tests

Unit tests must cover:

Domain rules
Business logic
Validation
Authorization rules
Tenant isolation logic
Important edge cases
8.2 Integration Tests

Integration tests must cover:

Database operations
Repository behavior
API/database interactions
Authentication
Authorization
Event publishing
External integrations
8.3 API Tests

All important APIs must have automated tests covering:

Success scenarios
Validation errors
Authentication failures
Authorization failures
Tenant isolation
Missing resources
Invalid state transitions
8.4 Multi-Tenant Tests

Mandatory scenarios include:

Tenant A → Tenant A data       ALLOWED

Tenant A → Tenant B data       DENIED

Tenant B → Tenant A data       DENIED

Tenant Admin → Own tenant     ALLOWED

Tenant Admin → Other tenant   DENIED

Platform Admin → permitted
platform operation             ALLOWED
8.5 Security Tests

Tests should cover:

Broken access control
Privilege escalation
Authentication bypass
Tenant isolation
Injection attacks
Improper input validation
Sensitive-data exposure
Insecure direct object references
8.6 Regression Testing

Every bug fix should include a regression test where practical.

8.7 Test Quality

Do not write tests merely to increase code coverage.

Tests must validate actual business behavior and security boundaries.

Critical security and tenancy rules must have explicit tests.

9. Documentation Requirements

Documentation is part of the product.

9.1 Architecture Documentation

Maintain:

docs/
├── architecture/
│   ├── overview.md
│   ├── control-plane.md
│   ├── data-plane.md
│   ├── tenancy.md
│   ├── security.md
│   ├── integrations.md
│   └── decisions/
9.2 API Documentation

All externally consumed APIs must have:

OpenAPI documentation
Request examples
Response examples
Authentication requirements
Authorization requirements
Error definitions
Version information
9.3 Domain Documentation

Each major domain must document:

Purpose
Responsibilities
Entities
Business rules
APIs
Events
Dependencies
Authorization model
9.4 Database Documentation

Important database structures must document:

Tables
Relationships
Primary keys
Foreign keys
Tenant boundaries
Indexing strategy
Data retention requirements
9.5 Architecture Decision Records

Significant architectural decisions must be recorded as ADRs.

Example:

docs/architecture/decisions/

ADR-001-tenancy-model.md
ADR-002-control-data-plane-boundary.md
ADR-003-database-selection.md
ADR-004-authentication-model.md

Each ADR should contain:

Context
Problem
Options Considered
Decision
Consequences
Alternatives Rejected
9.6 Documentation and Code

Documentation must be updated when architecture or behavior changes.

Do not allow documentation to describe an obsolete architecture.

10. Rules for Making Architectural Changes

Architectural changes require deliberate evaluation.

10.1 What Constitutes an Architectural Change?

Examples include:

Changing database technology
Changing tenancy strategy
Introducing a new service
Splitting an existing service
Changing Control Plane/Data Plane boundaries
Introducing a new messaging platform
Changing authentication architecture
Changing authorization architecture
Introducing a new persistence model
Changing deployment architecture
Introducing a new major framework
Changing API versioning strategy
Changing data residency strategy
10.2 Do Not Make Architectural Changes Automatically

Claude Code must NOT make significant architectural changes simply because an implementation appears easier.

Before making an architectural change:

Understand the existing architecture.
Search existing documentation.
Search existing ADRs.
Identify affected domains.
Identify affected APIs.
Identify security implications.
Identify tenancy implications.
Identify data migration requirements.
Identify operational impact.
Document the decision.
10.3 ADR Requirement

A significant architectural change requires an ADR.

Example:

ADR-XXX-title.md

The ADR must explain:

Problem
Current Architecture
Proposed Change
Why the Change Is Needed
Alternatives
Security Impact
Multi-Tenancy Impact
Performance Impact
Operational Impact
Migration Strategy
Rollback Strategy
Consequences
10.4 Backward Compatibility

Prefer backward-compatible changes.

Before changing an API, database contract, event contract, or external integration:

Identify consumers
Determine compatibility requirements
Define migration strategy
Define deprecation strategy
Add regression tests
10.5 Database Changes

Database changes must consider:

Existing tenants
Existing data
Migration duration
Backward compatibility
Rollback
Index impact
Locking
Performance
Data integrity

Never casually drop or rename production columns/tables.

10.6 Data Migration

Large data migrations must be:

Idempotent
Restartable
Observable
Tested
Auditable
Designed for failure recovery
10.7 Dependency Changes

Before introducing a new dependency:

Check whether an existing dependency can solve the problem.
Evaluate maintenance status.
Evaluate security history.
Evaluate licensing.
Evaluate operational complexity.
Evaluate bundle/runtime impact.
Document the reason for introduction.

Avoid dependency proliferation.
