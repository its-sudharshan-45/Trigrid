> **Status:** Original design document (written before implementation). Where this conflicts with the shipped code — e.g. Redis/Kafka, which the v1.0 deployment deliberately does not use — the README architecture section and docs/PHASE12_IMPLEMENTATION.md are authoritative.

# Trigrid — Project Overview

> **Build once. Automate everything.**

| | |
|---|---|
| **Project** | Trigrid |
| **Document** | 01 · Project Overview |
| **Version** | 1.0 |
| **Status** | Approved for implementation |
| **Last updated** | December 2026 |
| **Author** | Sudharshan N |
| **Category** | SaaS · Developer Tools · Business Process Automation |
| **Difficulty** | Advanced |

---

## Table of Contents

1. [Introduction](#1-introduction)
2. [Problem Statement](#2-problem-statement)
3. [Vision and Objectives](#3-vision-and-objectives)
4. [Proposed Solution](#4-proposed-solution)
5. [Target Users](#5-target-users)
6. [Main Features](#6-main-features)
7. [Real-World Use Cases](#7-real-world-use-cases)
8. [Technology Stack at a Glance](#8-technology-stack-at-a-glance)
9. [Project Scope and Limitations](#9-project-scope-and-limitations)
10. [Expected Outcomes](#10-expected-outcomes)
11. [Success Metrics](#11-success-metrics)
12. [Documentation Map](#12-documentation-map)
13. [Glossary](#13-glossary)

---

## 1. Introduction

**Trigrid** is a full-stack workflow automation platform. It lets users design automated workflows visually, connect them to events, and have a Java backend execute them reliably in the background, with no manual effort and no code written by the end user.

A workflow in Trigrid is built from three kinds of building blocks:

| Block | Purpose | Example |
|---|---|---|
| **Trigger** | Decides *when* a workflow starts | A webhook arrives, or it is 9 AM |
| **Condition** | Decides *which path* to take | Payment status equals `SUCCESS` |
| **Action** | Decides *what* to do | Send an email, call an API |

> **In one sentence:** Design a workflow once, and Trigrid runs it automatically every time the triggering event happens, retrying failures and recording everything.

The product has two halves:

- **The visual editor (frontend)** is how users design workflows.
- **The execution engine (backend)** is how workflows run. This is the real product. The editor is only the interface to it.

---

## 2. Problem Statement

Individuals, teams, and businesses repeat the same tasks every day:

- Sending a welcome email whenever a customer registers.
- Processing an order after a payment succeeds.
- Reminding customers about pending invoices.
- Copying data between applications.
- Generating and sending daily reports.
- Watching APIs and alerting an admin when they fail.

Doing this by hand causes three problems:

1. **Wasted time.** Skilled people spend hours on mechanical work.
2. **Human error.** Steps are skipped, duplicated, or done late.
3. **No visibility.** Nobody can say whether a task actually ran, failed, or ran twice.

Existing automation platforms solve part of this, but they often come with per-task pricing, limited customization, vendor lock-in, and little transparency into how execution, retries, and failures are handled.

---

## 3. Vision and Objectives

### 3.1 Vision

> Trigrid should behave like a miniature automation infrastructure platform, not another CRUD application.

### 3.2 Primary Objectives

| # | Objective |
|---|---|
| O1 | Let users build workflows visually with triggers, conditions, and actions. |
| O2 | Execute workflows automatically, asynchronously, and reliably. |
| O3 | Handle failures gracefully with retries, exponential backoff, and idempotency. |
| O4 | Give users full visibility into every execution through status, steps, and logs. |
| O5 | Convert plain-English instructions into workflow drafts using an LLM, with human approval. |
| O6 | Keep the platform secure: no arbitrary code execution, encrypted credentials, SSRF protection. |
| O7 | Deliver a tested, documented, containerized, deployable product. |

### 3.3 Non-Goals

Trigrid will **not** attempt, in the initial releases:

- Microservices, Kubernetes, or multi-region deployment.
- Hundreds of third-party integrations.
- Billing and subscription management.
- An autonomous AI agent that executes actions without user approval.
- Running user-supplied code (scripts, Java, JavaScript) inside workflows.

---

## 4. Proposed Solution

Trigrid follows a four-stage lifecycle:

```mermaid
flowchart LR
    A[1. Design<br/>Visual editor] --> B[2. Trigger<br/>Webhook / Schedule /<br/>Manual / App event]
    B --> C[3. Execute<br/>Engine runs nodes,<br/>evaluates conditions,<br/>retries failures]
    C --> D[4. Monitor<br/>History, step results,<br/>logs, alerts]
```

### Example: Automated Customer Onboarding

```mermaid
flowchart LR
    T([Webhook Trigger<br/>new customer]) --> C{Condition<br/>email is not empty?}
    C -- true --> E[Send welcome email]
    E --> D[Save customer record]
    C -- false --> L[Log invalid payload]
```

1. An external system sends `POST /api/webhooks/{token}` with the new customer's data.
2. Trigrid validates the request, creates an execution, and queues it.
3. A worker checks the condition, sends the email, and writes the record.
4. If the email provider is temporarily down, Trigrid retries after 5s, 10s, then 20s.
5. The user sees every step, its output, and its duration in the execution history.

---

## 5. Target Users

| Persona | Description | What they need |
|---|---|---|
| **Developer** | Builds apps and integrations | Webhook processing, API monitoring, reliable HTTP calls |
| **Small business owner** | Runs a shop or service | Order notifications, invoice reminders, scheduled reports |
| **HR / operations staff** | Handles repetitive process work | Onboarding reminders, document collection, notifications |
| **College administrator** | Manages student processes | Registration notices, attendance alerts, exam reminders |
| **Marketing user** | Manages leads | Lead follow-up emails, customer notifications |
| **Platform admin** | Operates the Trigrid instance | User management, platform-wide health visibility |

---

## 6. Main Features

| Area | Feature | Tier |
|---|---|---|
| Accounts | Registration, login, profile, change password | MVP |
| Accounts | Password reset by email, account lockout, refresh tokens | Advanced |
| Dashboard | Workflow counts, execution stats, recent activity | MVP |
| Visual editor | Drag-and-drop canvas, node configuration panels, save/load | MVP |
| Triggers | Webhook, Manual, Scheduled, Application Event | MVP (App Event: Advanced) |
| Actions | Send Email, HTTP Request, Database, Notification, Delay, Log | MVP (Delay, Notification: Advanced) |
| Conditions | Equals, Not equals, Greater/Less than, Contains, Is empty | MVP |
| Execution engine | Ordered node processing, data passing between nodes | MVP |
| Monitoring | Execution history, step results, error logs | MVP |
| Reliability | Retry with exponential backoff, idempotency, manual retry | Advanced |
| Infrastructure | Redis (cache, locks, rate limits), Kafka (async jobs) | Advanced |
| Versioning | Every save creates an immutable version (MVP, internal); version history UI and restore (Advanced) | MVP / Advanced |
| Real-time | Live execution updates over WebSockets | Advanced |
| AI | Natural language to workflow draft, with validation and approval | Advanced |
| DevOps | Docker Compose, GitHub Actions CI/CD | Advanced |

> See [02_REQUIREMENTS.md](02_REQUIREMENTS.md) for the full, prioritized, ID-numbered list.

---

## 7. Real-World Use Cases

| Domain | Automations |
|---|---|
| **E-commerce** | New order alerts, payment verification, order status updates, confirmation emails |
| **HR** | Employee onboarding, interview scheduling notices, document reminders |
| **College administration** | Student registration notices, attendance alerts, exam reminders |
| **Software development** | API monitoring, webhook processing, failure alerts, scheduled HTTP calls |
| **Marketing** | Lead capture, follow-up emails, customer notifications |
| **Small business** | Invoice reminders, customer notices, scheduled reports |

---

## 8. Technology Stack at a Glance

| Layer | Technology |
|---|---|
| Frontend | React, **TypeScript** (strict), Tailwind CSS, React Flow (`@xyflow/react`), Axios, Zustand |
| Backend | Java 21 (LTS), Spring Boot, Spring Security, Spring Data JPA / Hibernate, Maven |
| Auth | JWT, BCrypt |
| Database | **PostgreSQL hosted on Supabase** (used purely as managed PostgreSQL), with Flyway migrations |
| Cache and messaging | Redis, Apache Kafka |
| AI | LLM API (workflow generation only) |
| Testing | JUnit 5, Mockito, Spring Boot Test, Testcontainers |
| DevOps | Docker, Docker Compose, GitHub Actions |
| Hosting (low-cost) | Vercel (frontend), Render or similar (backend), Supabase (PostgreSQL) |

> Java 21 is the recommended baseline. Use a newer LTS only if every dependency supports it.
>
> **Stack decisions:** the frontend is React with TypeScript in strict mode; the backend is Java Spring Boot; the database is PostgreSQL on Supabase. Supabase is used **only** as managed PostgreSQL. Trigrid does not use Supabase Auth, Storage, Realtime, or its client SDK, and the browser never talks to Supabase directly. See [04 §10](04_DATABASE_DESIGN.md#10-hosting-on-supabase).

---

## 9. Project Scope and Limitations

### 9.1 In Scope

**MVP (must have)**

- Authentication and workflow ownership
- Workflow CRUD (every save creates an immutable version) and visual builder
- Webhook, manual, and basic scheduled triggers
- Email and HTTP actions, condition builder
- Core execution engine, execution history, basic failure handling

**Advanced version**

- Retry with exponential backoff, idempotency
- Redis and Kafka integration
- Version history and restore, real-time monitoring
- AI workflow generation
- Docker and CI/CD

**Future enhancements**

- Multi-tenant organizations and team collaboration
- Integration marketplace and workflow templates
- Usage analytics, subscriptions, billing

### 9.2 Out of Scope

Kubernetes, microservices, complex billing, large integration catalogs, autonomous AI agents, user-defined code execution.

### 9.3 Known Limitations

| Limitation | Reason |
|---|---|
| Single deployable unit (modular monolith) | Simplicity first; module boundaries allow later extraction |
| Workflow graphs are tree-shaped in the MVP (no joins/merges) | Keeps execution semantics simple and testable |
| Fixed set of triggers and actions | Every operation must be predefined, validated, and permission-controlled |
| Free-tier hosting limits | Cold starts, resource caps, and Supabase Free pausing a project after a week of inactivity (plus a 500 MB database and no automatic backups) may affect demos |
| AI output is a *draft* only | LLMs can be wrong; humans approve and the backend validates |

---

## 10. Expected Outcomes

**Product outcomes**

- A working, deployed platform that automates the onboarding scenario end to end.
- A live demo that shows design, execution, failure, retry, and AI generation.

**Technical outcomes**

- A reliable execution engine with a state machine, retries, and idempotency.
- Event-driven processing with Kafka and Redis-backed coordination.
- A secured API with encrypted credentials and SSRF protection.
- Automated tests and a CI pipeline.

**Learning and career outcomes**

- Hands-on mastery of Java, Spring Boot, JPA, Spring Security, and asynchronous design.
- A portfolio project with real system-design depth, ready for technical interviews.

---

## 11. Success Metrics

| Metric | Target |
|---|---|
| Onboarding demo works end to end | 100% reproducible |
| Execution engine unit-test coverage | ≥ 85% line coverage |
| Overall backend coverage | ≥ 70% |
| Webhook acknowledgement latency (p95) | < 300 ms |
| Duplicate executions for the same event ID | 0 |
| Duplicate external side effects after retries | Prevented where the target supports idempotency; minimized and documented otherwise (e.g. SMTP) |
| Plaintext secrets in database or logs | 0 |
| Fresh clone to running app via Docker Compose | One command |

---

## 12. Documentation Map

| # | Document | Purpose |
|---|---|---|
| 01 | `PROJECT_OVERVIEW.md` | Vision, scope, and outcomes *(this document)* |
| 02 | `REQUIREMENTS.md` | Functional and non-functional requirements |
| 03 | `SYSTEM_ARCHITECTURE.md` | Technical architecture and lifecycle |
| 04 | `DATABASE_DESIGN.md` | Schema, relationships, indexes |
| 05 | `API_DOCUMENTATION.md` | REST API contract |
| 06 | `WORKFLOW_ENGINE.md` | Execution engine design |
| 07 | `SECURITY.md` | Security standards |
| 08 | `IMPLEMENTATION_ROADMAP.md` | Phases, tasks, milestones |
| 09 | `TESTING_STRATEGY.md` | Quality assurance plan |
| 10 | `DEVELOPMENT_GUIDELINES.md` | Conventions and project rules |

---

## 13. Glossary

| Term | Meaning |
|---|---|
| **Workflow** | A saved automation made of a trigger, nodes, and connections |
| **Node** | One block in a workflow (trigger, condition, or action) |
| **Edge** | A connection between two nodes |
| **Trigger** | The event that starts a workflow |
| **Action** | An operation a workflow performs |
| **Execution** | One run of a workflow |
| **Step** | The result of one node within an execution |
| **Idempotency** | Processing the same event multiple times has the same effect as processing it once |
| **Exponential backoff** | Increasing the wait between retries (5s, 10s, 20s...) |
| **SSRF** | Server-Side Request Forgery: tricking the server into calling internal addresses |
| **Modular monolith** | One deployable application with strict internal module boundaries |

---

**Next:** [02 · Requirements →](02_REQUIREMENTS.md)
