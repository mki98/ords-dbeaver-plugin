# Optional Demo Fixture

These SQL\*Plus scripts create an isolated `ORDS_NAV_DEMO` schema with a single sample ORDS module (`demo.sample` -> `hello/` -> `GET`) so you can explore ORDS Navigator without touching an existing schema.

## Prerequisites

- An Oracle Database PDB (for example `XEPDB1` or `FREEPDB1`) with **ORDS** already installed (`ORDS_METADATA`, the `ORDS` PL/SQL package, and `USER_ORDS_*` views).
- SQL\*Plus (`sqlplus`).

## Steps

1. **Preflight check (SYSDBA)** — verify ORDS is installed in your target PDB:
   ```sql
   sqlplus / as sysdba @sql/00-ords-preflight.sql
   ```
2. **Create the demo user (SYSDBA)** — prompts for the target PDB name and a password for `ORDS_NAV_DEMO` (refuses to overwrite if the user already exists):
   ```sql
   sqlplus / as sysdba @sql/01-create-test-user.sql
   ```
3. **Seed the sample ORDS module (as `ORDS_NAV_DEMO`)**:
   ```sql
   sqlplus ORDS_NAV_DEMO@localhost:1521/XEPDB1 @sql/02-seed-test-schema.sql
   ```
4. **Inspect in DBeaver** — connect as `ORDS_NAV_DEMO` and expand:
   `ORDS_NAV_DEMO > REST Resources > demo.sample > Templates > hello/ > Handlers > GET`.

## Cleanup

When you are finished with the demo schema, connect to the target PDB as `ORDS_NAV_DEMO` (or SYSDBA) to remove ORDS metadata and drop the user:

```sql
-- As ORDS_NAV_DEMO:
EXEC ORDS.DROP_REST_FOR_SCHEMA(p_schema => 'ORDS_NAV_DEMO');
COMMIT;

-- As SYSDBA in the target PDB:
DROP USER ORDS_NAV_DEMO CASCADE;
```
