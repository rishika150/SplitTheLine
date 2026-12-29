-- An organizer can remove an event once it is over and its export has been saved. Only the transaction that says so
-- can do it, only for that one event, and it can still change nothing. Everything else stays protected as before.

-- That there was an event, and what its last export looked like. Nothing about its phones, tickets or people at doors.
CREATE TABLE removed_event (
    id uuid PRIMARY KEY,
    organizer_id bigint NOT NULL REFERENCES organizer,
    removed_at timestamptz NOT NULL DEFAULT now(),
    export_digest bytea NOT NULL CHECK (length(export_digest) = 32)
);

CREATE FUNCTION is_being_removed(event uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT COALESCE(current_setting('organizer.removing', true), '') = event::text
$$;

CREATE OR REPLACE FUNCTION refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND is_being_removed(OLD.event_id) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION '% cannot be changed or removed', TG_TABLE_NAME USING ERRCODE = 'restrict_violation';
END $$;

CREATE OR REPLACE FUNCTION keep_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT is_being_removed(OLD.event_id)
            AND EXISTS (SELECT 1 FROM event WHERE id = OLD.event_id AND manifest IS NOT NULL) THEN
        RAISE EXCEPTION '% cannot be changed or removed', TG_TABLE_NAME USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN OLD;
END $$;

CREATE OR REPLACE FUNCTION keep_conclusion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND is_being_removed(OLD.event_id) THEN
        RETURN OLD;
    END IF;
    IF TG_OP = 'DELETE' OR OLD.ended_at IS NOT NULL
            OR (NEW.id, NEW.event_id, NEW.at, NEW.organizer_id, NEW.evidence_revision, NEW.admitted)
                IS DISTINCT FROM
                (OLD.id, OLD.event_id, OLD.at, OLD.organizer_id, OLD.evidence_revision, OLD.admitted) THEN
        RAISE EXCEPTION 'a conclusion cannot be changed or removed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION keep_sealed_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND is_being_removed(OLD.id) THEN
        RETURN OLD;
    END IF;
    IF OLD.manifest IS NOT NULL AND (TG_OP = 'DELETE'
            OR NEW.manifest IS DISTINCT FROM OLD.manifest
            OR NEW.start_record IS DISTINCT FROM OLD.start_record
            OR NEW.issuer_key IS DISTINCT FROM OLD.issuer_key
            OR NEW.tickets IS DISTINCT FROM OLD.tickets
            OR NEW.evidence_revision < OLD.evidence_revision) THEN
        RAISE EXCEPTION 'a sealed event cannot be changed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
END $$;

CREATE OR REPLACE FUNCTION keep_sealed_plan() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND is_being_removed(OLD.event_id) THEN
        RETURN OLD;
    END IF;
    IF EXISTS (SELECT 1 FROM event WHERE id = COALESCE(OLD.event_id, NEW.event_id) AND manifest IS NOT NULL)
            AND NOT (TG_TABLE_NAME = 'phone' AND TG_OP = 'UPDATE'
                AND to_jsonb(NEW) - 'heard_at' = to_jsonb(OLD) - 'heard_at') THEN
        RAISE EXCEPTION 'a sealed event cannot be changed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
END $$;
