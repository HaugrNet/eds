-- The requests of the tests on PostgreSQL take these in place of the locks of the queue before a row (Turnstile). The path
-- of the schemas has this one before pg_catalog.

-- An advisory lock counts in the whole database, where the test classes run at the same time, each in a schema of its
-- own with rows of the same IDs: so each has numbers of its own.
CREATE FUNCTION eds_space(space INTEGER) RETURNS INTEGER LANGUAGE sql AS $$ SELECT space # hashtext(current_schema()) $$;

CREATE FUNCTION pg_advisory_xact_lock(space INTEGER, given INTEGER) RETURNS VOID LANGUAGE sql AS $$
  SELECT pg_catalog.pg_advisory_xact_lock(eds_space(space), given)
$$;

-- Who has locked a row, and how. An extension counts in the whole database, so one test class after the other asks for it.
DO $$ BEGIN
  PERFORM pg_catalog.pg_advisory_xact_lock(hashtext('pgrowlocks'), 0);
  CREATE EXTENSION IF NOT EXISTS pgrowlocks SCHEMA public;
END $$;

-- Whether the transaction has locked the row at that place, alone or beside others. The key check of a reference to the
-- row doesn't count, as the job passes that one. The column xmax alone doesn't tell: for several holders it is a number of
-- another kind, which can be the one of the transaction by chance.
CREATE FUNCTION eds_locked(relation TEXT, place TID, own XID) RETURNS BOOLEAN LANGUAGE sql AS $$
  SELECT EXISTS (SELECT 1 FROM public.pgrowlocks(quote_ident(current_schema()) || '.' || relation) l, unnest(l.xids, l.modes) AS h(xid, mode)
    WHERE l.locked_row = place AND h.xid = own AND h.mode NOT LIKE '%Key Share')
$$;

-- Refuses a transaction which has written or locked the row before it passes its queue, as that one and the job which
-- replaces the MasterKey could wait for each other.
CREATE FUNCTION pg_advisory_xact_lock_shared(space INTEGER, given INTEGER) RETURNS VOID LANGUAGE plpgsql AS $$
DECLARE
  own XID := pg_current_xact_id_if_assigned()::xid;
  written BOOLEAN := FALSE;
  locked BOOLEAN := FALSE;
BEGIN
  IF own IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pg_locks WHERE locktype = 'advisory' AND objsubid = 2 AND pid = pg_backend_pid()
      AND classid::BIGINT = (eds_space(space)::BIGINT & 4294967295) AND objid = given::oid) THEN
    IF space = x'45444D42'::INTEGER THEN
      SELECT xmin = own, eds_locked('eds_members', ctid, own) INTO written, locked FROM eds_members WHERE id = given;
    ELSIF space = x'45445452'::INTEGER THEN
      SELECT xmin = own, eds_locked('eds_trustees', ctid, own) INTO written, locked FROM eds_trustees WHERE id = given;
    END IF;
    IF written OR locked THEN
      RAISE EXCEPTION 'The row % was written or locked before its queue was passed (written %, locked %).', given, written, locked;
    END IF;
  END IF;
  PERFORM pg_catalog.pg_advisory_xact_lock_shared(eds_space(space), given);
END $$;

-- Nobody else sees a row which the transaction has made, so its own queue counts as passed.
CREATE FUNCTION eds_new_row() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_catalog.pg_advisory_xact_lock_shared(eds_space(TG_ARGV[0]::INTEGER), NEW.id::INTEGER);
  RETURN NEW;
END $$;
CREATE TRIGGER eds_new_member BEFORE INSERT ON eds_members FOR EACH ROW EXECUTE FUNCTION eds_new_row('1162104130');
CREATE TRIGGER eds_new_trustee BEFORE INSERT ON eds_trustees FOR EACH ROW EXECUTE FUNCTION eds_new_row('1162105938');
