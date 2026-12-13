-- Run through SQL*Plus as SYSDBA against a target PDB with ORDS installed.
-- This file creates one new demo user and refuses to overwrite an existing one.
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET VERIFY OFF ECHO OFF
ACCEPT target_pdb CHAR PROMPT 'Target PDB (e.g. XEPDB1): '
ALTER SESSION SET CONTAINER = &target_pdb;

ACCEPT demo_password CHAR PROMPT 'New password for ORDS_NAV_DEMO: ' HIDE

DECLARE
  l_count PLS_INTEGER;
BEGIN
  SELECT COUNT(*) INTO l_count FROM DBA_USERS WHERE USERNAME = 'ORDS_NAV_DEMO';
  IF l_count <> 0 THEN
    RAISE_APPLICATION_ERROR(-20014, 'ORDS_NAV_DEMO already exists; refusing to change it');
  END IF;
END;
/

CREATE USER ORDS_NAV_DEMO IDENTIFIED BY "&demo_password" ACCOUNT UNLOCK;
GRANT CREATE SESSION TO ORDS_NAV_DEMO;
UNDEFINE demo_password
UNDEFINE target_pdb
PROMPT ORDS_NAV_DEMO created. Run 02-seed-test-schema.sql while connected as ORDS_NAV_DEMO.
EXIT
