\set grafana_password `cat /run/secrets/grafana_db_password`
CREATE ROLE grafana LOGIN PASSWORD :'grafana_password';
REVOKE CONNECT ON DATABASE grafana FROM PUBLIC;
ALTER DATABASE grafana OWNER TO grafana;
ALTER SCHEMA public OWNER TO grafana;
