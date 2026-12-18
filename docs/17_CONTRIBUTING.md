# Contributing Guide

## 1. Development workflow

1.  Create an issue with context and acceptance criteria.
2.  Create a short-lived branch.
3.  Implement the smallest coherent change.
4.  Add or update tests.
5.  Update API, schema and relevant documentation.
6.  Open a pull request.
7.  Obtain review and required CI checks.
8.  Merge and deploy through the release pipeline.

## 2. Branch names

-   `feature/<short-description>`
-   `fix/<short-description>`
-   `docs/<short-description>`
-   `chore/<short-description>`

## 3. Coding standards

-   Follow formatter and linter configuration.
-   Prefer explicit types and small cohesive modules.
-   Keep domain logic framework-independent.
-   Use constructor injection.
-   Avoid hidden cross-module database writes.
-   Never log secrets or unnecessary personal data.
-   Use migrations for all schema changes.
-   Make retryable operations idempotent.

## 4. Pull request checklist

-   [ ] Requirement and acceptance criteria linked.
-   [ ] Tenant scope reviewed.
-   [ ] Authorization and consent reviewed.
-   [ ] Tests added/updated.
-   [ ] API/OpenAPI updated.
-   [ ] Database migration included if needed.
-   [ ] Metrics/logging added where relevant.
-   [ ] No secrets or personal data in logs.
-   [ ] Rollback/forward recovery considered.
-   [ ] Documentation updated.

## 5. Commit messages

Use conventional style: - `feat: add event ingestion endpoint` -
`fix: prevent duplicate provider receipt` -
`docs: clarify consent model` - `test: add tenant isolation cases` -
`refactor: extract sms provider adapter`
