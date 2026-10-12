# Clinical Trial Management System

# Architecture

**Document:** `docs/architecture/architecture.md`
**Version:** 1.0
**Status:** Proposed
**Scope:** SaaS Platform Architecture

---

# 1. Architecture Overview

The Clinical Trial Management System (CTMS) is designed as a cloud-native, multi-tenant SaaS platform consisting of:

1. Control Plane
2. Data Plane
3. Shared Platform Services
4. Identity and Access Management
5. Integration Layer
6. AI and Intelligence Platform
7. Observability and Security Platform

The architecture separates platform-management responsibilities from tenant clinical-trial business data.

The primary architectural principle is:

> **The Control Plane manages tenants and platform resources. The Data Plane manages tenant clinical-trial operations and business data.**

---

# 2. High-Level Architecture

```text
                         ┌───────────────────────┐
                         │       Users           │
                         │                       │
                         │ Sponsor / CRO /       │
                         │ Clinical Operations   │
                         └───────────┬───────────┘
                                     │
                                     ▼
                         ┌───────────────────────┐
                         │       Web / API       │
                         │       Gateway         │
                         └───────────┬───────────┘
                                     │
                    ┌────────────────┴────────────────┐
                    │                                 │
                    ▼                                 ▼
          ┌─────────────────────┐           ┌─────────────────────┐
          │    CONTROL PLANE    │           │     DATA PLANE      │
          │                     │           │                     │
          │ Tenant Management   │           │ Organization        │
          │ Provisioning        │           │ Users               │
          │ Resource Registry   │           │ Studies             │
          │ Configuration       │           │ Sites               │
          │ Entitlements        │           │ Investigators       │
          │ Platform Audit      │           │ Tasks               │
          │                     │           │ Monitoring           │
          └──────────┬──────────┘           │ Issues              │
                     │                      │ Milestones          │
                     │                      │ Clinical Data       │
                     │                      └──────────┬──────────┘
                     │                                 │
                     └──────────────┬──────────────────┘
                                    │
                                    ▼
                         ┌───────────────────────┐
                         │  Shared Platform      │
                         │      Services         │
                         │                       │
                         │ Identity              │
                         │ Workflow              │
                         │ Notification          │
                         │ Audit                 │
                         │ File / Document       │
                         │ Search                │
                         │ AI / Intelligence     │
                         └───────────┬───────────┘
                                     │
                                     ▼
                         ┌───────────────────────┐
                         │    External Systems   │
                         │                       │
                         │ EDC / eTMF / RTSM     │
                         │ ERP / HR              │
                         │ Identity Providers    │
                         │ Data / BI Platforms   │
                         └───────────────────────┘
```

---

# 3. Architectural Domains

The platform is divided into the following major domains.

```text
CTMS
│
├── Control Plane
│
├── Data Plane
│
├── Shared Platform Services
│
├── Identity & Access
│
├── Integration Platform
│
├── AI & Intelligence
│
└── Infrastructure / Observability
```

Each domain has a defined responsibility and should avoid unnecessary coupling with other domains.

---

# 4. Control Plane

## 4.1 Purpose

The Control Plane manages the SaaS platform and its tenants.

It is responsible for platform-level lifecycle and resource management.

The Control Plane does **not** own tenant clinical-trial business data.

## 4.2 Responsibilities

The Control Plane manages:

* Tenant registration
* Tenant lifecycle
* Tenant provisioning
* Tenant suspension
* Tenant deactivation
* Tenant resource registry
* Tenant configuration
* Subscription
* Entitlements
* Platform-level audit
* Platform administration
* Data-plane resource discovery

## 4.3 Initial Control Plane Modules

```text
control-plane/
│
├── tenant-management
├── tenant-provisioning
├── resource-registry
├── configuration
├── entitlement
└── audit
```

These may initially be implemented as modular components within one deployable application.

They do not need to become independent microservices immediately.

---

# 5. Data Plane

## 5.1 Purpose

The Data Plane contains tenant-specific clinical trial application functionality and business data.

The Data Plane is where the CTMS actually operates for a customer.

## 5.2 Responsibilities

The Data Plane manages:

* Organizations
* Users
* Roles
* Studies
* Study teams
* Countries
* Sites
* Investigators
* Subjects / enrollment operational data
* Tasks
* Milestones
* Monitoring
* Issues
* Vendors
* Financial information
* Operational documents
* Clinical trial business data
* Tenant-specific workflows

## 5.3 Initial Data Plane Modules

```text
data-plane/
│
├── organization
├── user-management
├── study-management
├── site-management
├── investigator-management
├── milestone
├── task
├── issue
├── monitoring
├── vendor
├── financial
├── document
├── workflow
├── analytics
└── ai
```

Modules should initially be treated as logical boundaries.

They should not automatically become independent microservices.

---

# 6. Control Plane / Data Plane Boundary

The boundary between the Control Plane and Data Plane is a fundamental architecture decision.

## Control Plane owns

```text
Tenant
Tenant lifecycle
Tenant resources
Provisioning
Subscription
Entitlements
Platform configuration
Platform audit
```

## Data Plane owns

```text
Tenant users
Organizations
Studies
Sites
Investigators
Tasks
Milestones
Monitoring
Issues
Clinical trial business data
```

The Control Plane must not become a repository for tenant business data.

---

# 7. Dependency Rules

The following dependency rules are mandatory.

### Rule 1

Data Plane services must not directly access the Control Plane database.

Incorrect:

```text
Data Plane Service
       │
       └──── SELECT FROM control_plane_db.tenant
```

Correct:

```text
Data Plane
    │
    ▼
Control Plane API / Resource Registry
```

### Rule 2

The Control Plane must not directly manipulate tenant business tables.

### Rule 3

Communication between planes must use well-defined APIs or events.

### Rule 4

Database credentials must be scoped according to the owning domain.

### Rule 5

Shared platform services must not bypass tenant authorization.

---

# 8. Multi-Tenancy Architecture

The CTMS uses a logical multi-tenant architecture.

The initial Data Plane database strategy is:

> **PostgreSQL with schema-per-tenant isolation.**

Example:

```text
PostgreSQL Database
│
├── platform schema
│
├── tenant_acme
│   ├── users
│   ├── studies
│   ├── sites
│   ├── investigators
│   └── tasks
│
├── tenant_xyz
│   ├── users
│   ├── studies
│   ├── sites
│   ├── investigators
│   └── tasks
│
└── tenant_abc
    ├── users
    ├── studies
    ├── sites
    ├── investigators
    └── tasks
```

Each tenant has an independent PostgreSQL schema.

---

# 9. Tenant Isolation

Tenant isolation is a mandatory security boundary.

A request must establish tenant context before accessing tenant data.

Example:

```text
Request
   │
   ▼
Authentication
   │
   ▼
Tenant Resolution
   │
   ▼
Authorization
   │
   ▼
Tenant Context
   │
   ▼
Schema Resolution
   │
   ▼
Tenant Schema
```

Application code must never allow an arbitrary client request to select a database schema.

The schema must be resolved from trusted tenant context.

---

# 10. Tenant Resource Registry

The Control Plane maintains the authoritative mapping between a tenant and its Data Plane resources.

Conceptually:

```text
Tenant
  │
  ├── Tenant ID
  ├── Region
  ├── Deployment Tier
  ├── Data Plane
  ├── Database
  └── Schema
```

Example:

```text
tenant_id       = TENANT-001
region          = ap-south-1
data_plane      = DP-01
database        = ctms_data_01
schema          = tenant_001
status          = ACTIVE
```

The Data Plane should not maintain an independent authoritative copy of this infrastructure mapping.

---

# 11. Tenant Lifecycle

The tenant lifecycle is:

```text
REQUESTED
    │
    ▼
CREATED
    │
    ▼
PROVISIONING
    │
    ▼
ACTIVE
    │
    ├───────────────┐
    ▼               │
SUSPENDED           │
    │               │
    ▼               │
ACTIVE ◄────────────┘
    │
    ▼
DEACTIVATED
```

Provisioning must be idempotent.

A failed provisioning operation must not result in an incorrectly marked `ACTIVE` tenant.

---

# 12. Identity Architecture

Authentication should preferably be delegated to an external Identity Provider.

Examples:

* Microsoft Entra ID
* Okta
* Auth0
* Other enterprise OIDC/SAML providers

Conceptual flow:

```text
User
 │
 ▼
Identity Provider
 │
 │ ID Token / Access Token
 ▼
CTMS
 │
 ▼
Tenant Resolution
 │
 ▼
Authorization
 │
 ▼
Data Plane
```

The CTMS should not unnecessarily store authentication credentials.

---

# 13. Tenant Users

Tenant application users primarily belong to the Data Plane.

Example:

```text
Data Plane

user
user_role
user_permission
study_user
site_user
```

The Control Plane may maintain limited identity or membership information where required for platform administration.

The Control Plane should not become the master repository for tenant user profiles.

---

# 14. Authorization

Authorization will use multiple levels.

```text
Platform Authorization
        │
        ▼
Tenant Authorization
        │
        ▼
Application Authorization
        │
        ▼
Resource Authorization
```

Examples:

### Platform role

```text
PLATFORM_ADMIN
PLATFORM_OPERATOR
```

### Tenant role

```text
TENANT_ADMIN
TENANT_USER
```

### Application role

```text
STUDY_MANAGER
CLINICAL_OPERATIONS
CRA
SITE_MANAGER
```

Authorization must always include tenant context.

---

# 15. Database Architecture

## 15.1 Control Plane Database

The Control Plane uses a dedicated database.

Example:

```text
control_plane_db
```

Primary entities:

```text
tenant
tenant_resource
tenant_configuration
tenant_entitlement
subscription
provisioning_job
audit_event
```

## 15.2 Data Plane Database

Tenant business data resides in the Data Plane.

Initial strategy:

```text
PostgreSQL
    │
    ├── tenant_001
    ├── tenant_002
    ├── tenant_003
    └── ...
```

The physical deployment may evolve independently from the logical tenant architecture.

---

# 16. Database Isolation Evolution

The architecture should allow different isolation levels in the future.

```text
Tier 1
Shared PostgreSQL
Schema per tenant

        ↓

Tier 2
Dedicated database
per tenant

        ↓

Tier 3
Dedicated database
and infrastructure
```

This allows enterprise or highly regulated customers to receive stronger isolation without redesigning the application domain model.

---

# 17. API Architecture

The platform will use API-first design.

API categories:

```text
/api/v1/control-plane/*
/api/v1/tenant/*
```

and:

```text
/api/v1/studies/*
/api/v1/sites/*
/api/v1/tasks/*
/api/v1/issues/*
```

Control Plane APIs manage platform resources.

Data Plane APIs manage clinical trial operations.

API contracts should be documented using OpenAPI.

---

# 18. Event-Driven Architecture

Important lifecycle operations should generate domain events.

Examples:

```text
TenantCreated
TenantProvisioningStarted
TenantProvisioningCompleted
TenantProvisioningFailed
TenantSuspended
TenantActivated
TenantDeactivated
```

Data Plane examples:

```text
StudyCreated
StudyActivated
SiteCreated
SiteActivated
MilestoneCompleted
TaskCreated
IssueCreated
IssueResolved
```

Events should be:

* Versioned
* Idempotent
* Traceable
* Tenant-aware where applicable

---

# 19. Shared Platform Services

Shared capabilities should be implemented as platform services.

Initial candidates:

```text
Identity
Authorization
Notification
Workflow
Audit
Document/File
Search
Eventing
AI
Observability
```

Shared services must not create hidden coupling between Control Plane and Data Plane.

---

# 20. Workflow Architecture

Workflow should be configurable.

Example:

```text
Site Qualification
       │
       ▼
Review
       │
       ▼
Approval
       │
       ▼
Site Activation
```

Workflow definitions should be configuration-driven where practical.

Customer-specific workflow configuration should remain tenant-scoped.

---

# 21. AI Architecture

AI is a platform capability.

Conceptually:

```text
                 AI PLATFORM
                     │
        ┌────────────┼────────────┐
        ▼            ▼            ▼
    AI Gateway    RAG/Search    Agents
        │            │            │
        └────────────┼────────────┘
                     ▼
              Model Providers
```

AI requests must pass through authorization and tenant isolation controls.

AI components must not directly bypass application authorization to retrieve tenant data.

AI access should follow:

```text
User
 ↓
Authentication
 ↓
Authorization
 ↓
Tenant Context
 ↓
Data Access Policy
 ↓
AI Retrieval / Tool
 ↓
Model
```

AI operations should be auditable where appropriate.

---

# 22. Integration Architecture

The CTMS will integrate with external clinical and enterprise systems.

```text
                     CTMS
                      │
             Integration Platform
                      │
       ┌──────────────┼───────────────┐
       ▼              ▼               ▼
      EDC            eTMF            ERP
       │              │               │
      RTSM           HR              BI
```

Integration mechanisms may include:

* REST
* Webhooks
* Events
* Batch processing
* Secure file exchange

External integrations must not directly access tenant databases.

---

# 23. Security Architecture

Security is a cross-cutting platform capability.

The platform must implement:

* Authentication
* Authorization
* Tenant isolation
* Encryption
* Secrets management
* Audit logging
* Secure API access
* Least privilege
* Secure service-to-service communication
* Vulnerability management

Security controls must apply to both Control Plane and Data Plane.

---

# 24. Audit Architecture

Audit logging should be centralized but domain-aware.

Example:

```text
Control Plane
      │
      ├── Tenant created
      ├── Tenant suspended
      └── Configuration changed

Data Plane
      │
      ├── Study created
      ├── Site activated
      ├── User permission changed
      └── Clinical operation updated
```

Audit records should contain:

```text
actor
tenant
timestamp
action
resource
resource_id
source
correlation_id
previous_value
new_value
```

Where applicable.

---

# 25. Observability

All services must support:

### Logging

Structured logs in machine-readable format.

### Metrics

Examples:

```text
API latency
API error rate
provisioning success rate
tenant count
active studies
event processing latency
database connection usage
```

### Tracing

Distributed tracing must use correlation/trace identifiers.

Example:

```text
Request
   │
   ├── API Gateway
   ├── Tenant Management
   ├── Resource Registry
   └── Data Plane
```

The same trace ID should be propagated across service boundaries.

---

# 26. Deployment Architecture

The platform should be deployable using cloud-native infrastructure.

Logical deployment:

```text
                    Internet
                       │
                       ▼
                  API Gateway
                       │
             ┌─────────┴─────────┐
             ▼                   ▼
       Control Plane        Data Plane
             │                   │
             ▼                   ▼
       Control DB          Data DB Cluster
                                 │
                          ┌──────┼──────┐
                          ▼      ▼      ▼
                       Tenant1 Tenant2 Tenant3
```

Infrastructure may use:

* Containers
* Kubernetes
* Managed PostgreSQL
* Managed object storage
* Managed messaging/event infrastructure
* Managed secrets
* Managed observability

Specific cloud-provider decisions belong in infrastructure ADRs.

---

# 27. Service Boundary Principles

A capability should become an independent service only when there is a clear reason.

Potential reasons include:

* Independent scaling
* Independent deployment
* Independent ownership
* Strong security boundary
* Different availability requirements
* Significant workload isolation
* Technology isolation

Avoid creating microservices solely because a logical domain exists.

---

# 28. Modular Architecture

The initial implementation should favor modular architecture.

Example:

```text
Control Plane Application
│
├── Tenant Management Module
├── Provisioning Module
├── Resource Registry Module
├── Configuration Module
├── Entitlement Module
└── Audit Module
```

Similarly:

```text
Data Plane Application
│
├── Study Module
├── Site Module
├── Investigator Module
├── Task Module
├── Issue Module
└── Milestone Module
```

Modules must have explicit interfaces and dependencies.

This allows later extraction into services without forcing distributed-system complexity into V1.

---

# 29. API and Domain Layer Separation

Application code should follow clear layers.

```text
API / Controller
       │
       ▼
Application / Use Case
       │
       ▼
Domain
       │
       ▼
Infrastructure
       │
       ▼
Database / External Systems
```

Business logic should not reside in controllers.

Database-specific implementation should not leak into the domain layer.

---

# 30. Configuration Management

Configuration should be categorized as:

```text
Platform Configuration
Tenant Configuration
Application Configuration
Environment Configuration
Secrets
```

Secrets must never be committed to source control.

Tenant configuration must be tenant-scoped.

---

# 31. Data Classification

Data should be classified according to sensitivity.

At minimum:

```text
Public
Internal
Confidential
Sensitive
Regulated
```

Clinical and personally identifiable information must receive appropriate protection.

Detailed data classification and retention policies will be defined separately.

---

# 32. Data Residency

The architecture should support regional deployment.

Example:

```text
India
 └── Data Plane Region

US
 └── Data Plane Region

EU
 └── Data Plane Region
```

The Control Plane should maintain sufficient resource metadata to resolve the appropriate Data Plane region.

Data residency requirements must be enforced by provisioning and resource-routing policies.

---

# 33. Disaster Recovery

The platform should support:

* Automated backups
* Point-in-time recovery
* Database replication where required
* Recovery procedures
* Disaster recovery testing

Control Plane and Data Plane recovery strategies should be defined independently.

---

# 34. Architecture Principles

The following principles are mandatory:

1. **Tenant isolation is a security boundary.**
2. **Control Plane and Data Plane have separate responsibilities.**
3. **Business data belongs in the Data Plane.**
4. **The Control Plane must not directly manipulate tenant business data.**
5. **Data Plane services must not directly access the Control Plane database.**
6. **APIs and events are preferred for cross-domain communication.**
7. **Authentication should be delegated to an Identity Provider.**
8. **Authorization must always include tenant context.**
9. **Configuration should be externalized.**
10. **Secrets must never be stored in source code.**
11. **Important operations must be auditable.**
12. **APIs must be versioned.**
13. **Domain events must be versioned and idempotent.**
14. **Prefer modular architecture before microservice decomposition.**
15. **Architecture decisions must be documented using ADRs.**
16. **AI must operate within existing authorization and tenant boundaries.**
17. **No service may bypass established security boundaries for convenience.**

---

# 35. Architecture Decision Governance

Any change affecting the following requires an ADR:

* Control Plane / Data Plane boundary
* Multi-tenancy strategy
* Database architecture
* Identity architecture
* Authorization model
* Service boundaries
* Integration architecture
* AI architecture
* Data residency
* Security architecture

Implementation-level decisions that do not affect system architecture do not necessarily require an ADR.

---

# 36. Initial Technology Direction

The initial technology stack is expected to use:

### Backend

* Java
* Spring Boot

### Database

* PostgreSQL

### API

* REST
* OpenAPI

### Authentication

* OAuth 2.0
* OpenID Connect
* SAML where required

### Infrastructure

* Containers
* Kubernetes
* Cloud-managed infrastructure

### Messaging

* Event-driven messaging platform

### Frontend

* Modern web application framework

### Observability

* Centralized logging
* Metrics
* Distributed tracing

Specific technology selections should be finalized through ADRs before implementation.

---

# 37. Architecture Evolution

The architecture should evolve in the following direction:

```text
                 V1
                  │
        Modular SaaS Application
                  │
                  ▼
        Control Plane + Data Plane
                  │
                  ▼
        Strong Tenant Isolation
                  │
                  ▼
       Selective Service Extraction
                  │
                  ▼
        Event-Driven Architecture
                  │
                  ▼
          Intelligent CTMS
```

The architecture must optimize for maintainability and correctness before optimization for theoretical scale.

---

# 38. Summary

The CTMS architecture establishes a strong separation between platform management and clinical trial operations.

```text
                     CTMS
                      │
       ┌──────────────┴──────────────┐
       │                             │
       ▼                             ▼
 CONTROL PLANE                  DATA PLANE
       │                             │
 Tenant lifecycle               Clinical trials
 Provisioning                   Sites
 Resources                      Investigators
 Configuration                  Tasks
 Entitlements                   Monitoring
 Audit                          Issues
       │                         Milestones
       │                         Business Data
       │                             │
       └──────────────┬──────────────┘
                      │
              Shared Platform
                 Services
                      │
       ┌──────────────┼──────────────┐
       ▼              ▼              ▼
    Identity       Workflow        AI
    Audit          Events          Search
    Notification   Documents       Analytics
```

The architecture is intentionally designed to provide:

* Strong tenant isolation
* Clear Control Plane / Data Plane boundaries
* Enterprise security
* Regulatory readiness
* Horizontal scalability
* Configurable clinical workflows
* API-first integration
* AI extensibility
* Modular evolution
* Maintainable implementation