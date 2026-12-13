---
status: accepted
---

# Execute Handler SQL and PL/SQL inside the Handler editor

The Handler editor's SQL tab must support running statements and scripts directly against the connected Oracle schema (matching DBeaver's SQL Editor and Oracle SQL Developer's worksheet workflow) rather than opening a separate detached editor. Because `SQLEditorNested` lacks DBeaver's execution engine, we will first spike embedding DBeaver's full `SQLEditor` (keeping `Ctrl+S` wired to save the ORDS Handler and pre-filling `:bind` parameters from the Handler's Parameters tab), falling back to a custom JDBC runner with an embedded Result/Output pane only if `SQLEditor` conflicts with `MultiPageAbstractEditor`.

Execution must use an isolated Oracle session (separate from navigator metadata and `ORDS.DEFINE_HANDLER` saves) so saving a Handler never silently commits uncommitted test DML. Sessions default to Manual Commit (auto-commit off) with a toolbar toggle to switch anytime, no pre-execution confirmation prompt on explicit `COMMIT`/DDL, and display returned `OUT` parameter values and `DBMS_OUTPUT`.
