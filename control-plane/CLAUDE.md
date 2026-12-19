# CLAUDE.md

This repo builds the multitenant SaaS control plane using spec-driven development.

## Before any work
1. Read `specs/000-constitution.md`. Its rules are non-negotiable.
2. Read `specs/README.md` for decisions, stack and the spec index.
3. Work only on a spec whose status is approved. Read its `spec.md` in full.

## Workflow per spec
1. `spec.md` (what and why) is approved by the product owner.
2. Write `plan.md` in the same folder: design, data model, API contracts, risks. Stop for review.
3. Write `tasks.md`: small, ordered tasks; each names the acceptance criteria (AC-xxx-n) it satisfies. Stop for review.
4. Implement one task at a time, tests first. Run the tests. Every acceptance criterion maps to an automated test.

## Rules
- If a spec is ambiguous, do not guess: add the question to the spec's "Open questions" and to `specs/OPEN-QUESTIONS.md`, then stop.
- Never change `specs/000-constitution.md` or an approved `spec.md` without explicit approval.
- Every pull request names the spec and task it implements.
- Java is the main programming language (ADR-012). Stack: Java 21 + Spring Boot 4 (Gradle) for all services and business logic, PostgreSQL + Liquibase, Keycloak self-managed (realm per tenant), Redis for rate limits, React + TypeScript + Vite for UIs, Node.js BFF only, Python for read-only analytics.
- Tests touching isolation or identity run against real Postgres and Keycloak via Testcontainers.
