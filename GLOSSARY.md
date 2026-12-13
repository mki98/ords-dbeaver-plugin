# ORDS Management in DBeaver

Terms for managing Oracle REST Data Services resources from DBeaver Community.

## Language

**ORDS Resource**:
A REST definition owned by a database schema and managed through Oracle REST Data Services. In this project, the term covers **Module**, **Template**, and **Handler**.
_Avoid_: ORDS, endpoint

**REST-enabled Schema**:
A database schema enabled to expose REST resources through Oracle REST Data Services.

**Module**:
A named grouping of related REST definitions within a **REST-enabled Schema**.

**Template**:
A URI pattern within a **Module** that groups one or more **Handlers**.

**Handler**:
The definition of how one HTTP method is served for a **Template**.

**Handler Parameter**:
A named value accepted or produced by a **Handler**, with a defined binding and access method.

**Handler Worksheet Execution**:
Running a **Handler**'s SQL or PL/SQL directly against the connected Oracle schema from inside the **Handler** editor, independent of ORDS HTTP routing.
_Avoid_: script sheet, endpoint test

**Plugin Installer**:
An automated installer that adds, upgrades, or removes the ORDS and wallet plugins in a target DBeaver Community installation.
_Avoid_: dropins copy, manual update site


