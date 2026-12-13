---
status: accepted
---

# Manage ORDS through the existing Oracle connection

The DBeaver Community plugin manages schema-owned ORDS resources through Oracle's documented ORDS PL/SQL API and reads the corresponding user views using the active Oracle connection. This reuses DBeaver's wallet support and database authorization without separate credentials; the HTTP management API was considered, but does not provide the same clear coverage for the agreed create, edit, and delete operations. An optional ORDS base URL is used only for opening or testing a published endpoint.
