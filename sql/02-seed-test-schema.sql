-- Connect as ORDS_NAV_DEMO to the target PDB, then run this file.
-- Seed is intentionally one-time: it refuses to replace an existing module.
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET VERIFY OFF ECHO OFF SERVEROUTPUT ON

DECLARE
  l_count PLS_INTEGER;
BEGIN
  IF SYS_CONTEXT('USERENV', 'SESSION_USER') <> 'ORDS_NAV_DEMO' THEN
    RAISE_APPLICATION_ERROR(-20014, 'Connect as ORDS_NAV_DEMO before seeding');
  END IF;
  SELECT COUNT(*) INTO l_count FROM USER_ORDS_MODULES WHERE NAME = 'demo.sample';
  IF l_count <> 0 THEN
    RAISE_APPLICATION_ERROR(-20015, 'demo.sample already exists; refusing to replace descendants');
  END IF;

  ORDS.ENABLE_SCHEMA(
    p_enabled             => TRUE,
    p_schema              => 'ORDS_NAV_DEMO',
    p_url_mapping_type    => 'BASE_PATH',
    p_url_mapping_pattern => 'ords-nav-demo',
    p_auto_rest_auth      => FALSE);

  ORDS.DEFINE_MODULE(
    p_module_name => 'demo.sample',
    p_base_path   => '/demo/',
    p_status      => 'PUBLISHED');

  ORDS.DEFINE_TEMPLATE(
    p_module_name => 'demo.sample',
    p_pattern     => 'hello/');

  ORDS.DEFINE_HANDLER(
    p_module_name => 'demo.sample',
    p_pattern     => 'hello/',
    p_method      => 'GET',
    p_source_type => ORDS.source_type_collection_feed,
    p_source      => 'select ''hello from ORDS Navigator'' as message from dual');

  COMMIT;
  DBMS_OUTPUT.PUT_LINE('Seeded demo.sample / hello/ / GET');
END;
/

SELECT PARSING_SCHEMA, PATTERN FROM USER_ORDS_SCHEMAS;
SELECT ID, NAME, URI_PREFIX FROM USER_ORDS_MODULES WHERE NAME = 'demo.sample';
SELECT T.ID, T.MODULE_ID, T.URI_TEMPLATE
  FROM USER_ORDS_TEMPLATES T JOIN USER_ORDS_MODULES M ON M.ID = T.MODULE_ID
 WHERE M.NAME = 'demo.sample';
SELECT H.ID, H.TEMPLATE_ID, H.METHOD, H.SOURCE_TYPE
  FROM USER_ORDS_HANDLERS H JOIN USER_ORDS_TEMPLATES T ON T.ID = H.TEMPLATE_ID
  JOIN USER_ORDS_MODULES M ON M.ID = T.MODULE_ID
 WHERE M.NAME = 'demo.sample';
EXIT
