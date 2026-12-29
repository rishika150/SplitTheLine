-- One organizer's events, what their phones have handed in, and what was found in it.

CREATE TABLE organizer (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text NOT NULL UNIQUE CHECK (length(name) BETWEEN 1 AND 60),
    password text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE event (
    id uuid PRIMARY KEY,
    organizer_id bigint NOT NULL REFERENCES organizer,
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    phase text NOT NULL DEFAULT 'DRAFT'
        CHECK (phase IN ('DRAFT', 'SEALED', 'OPEN', 'CLOSING', 'CONCLUDED')),
    tickets integer NOT NULL CHECK (tickets >= 1),
    max_transfers smallint NOT NULL CHECK (max_transfers BETWEEN 0 AND 2),
    created_at timestamptz NOT NULL DEFAULT now(),
    -- Signed once and never again.
    manifest bytea,
    start_record bytea,
    -- Encrypted with a key that is not in this database.
    issuer_key bytea,
    -- Counts what has arrived, and up to where it has been looked at.
    evidence_revision bigint NOT NULL DEFAULT 0,
    examined_revision bigint NOT NULL DEFAULT -1,
    CHECK ((phase = 'DRAFT') = (manifest IS NULL)),
    CHECK ((manifest IS NULL) = (start_record IS NULL) AND (manifest IS NULL) = (issuer_key IS NULL))
);
CREATE INDEX event_by_organizer ON event (organizer_id, created_at);

CREATE TABLE phone (
    event_id uuid NOT NULL REFERENCES event ON DELETE CASCADE,
    device integer NOT NULL CHECK (device BETWEEN 1 AND 65535),
    role text NOT NULL CHECK (role IN ('SCANNER', 'SPARE')),
    public_key bytea,
    heard_at timestamptz,
    PRIMARY KEY (event_id, device)
);
-- One phone cannot take two places at an event.
CREATE UNIQUE INDEX phone_key_once ON phone (event_id, public_key);

CREATE TABLE lane (
    event_id uuid NOT NULL REFERENCES event ON DELETE CASCADE,
    position integer NOT NULL CHECK (position >= 0),
    label text NOT NULL,
    owner integer NOT NULL,
    PRIMARY KEY (event_id, position),
    FOREIGN KEY (event_id, owner) REFERENCES phone (event_id, device) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE ticket (
    event_id uuid NOT NULL REFERENCES event,
    number integer NOT NULL CHECK (number >= 1),
    envelope bytea NOT NULL,
    PRIMARY KEY (event_id, number)
);

-- Every upload that anybody has tried, with what became of it.
CREATE TABLE submission (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id uuid NOT NULL REFERENCES event,
    received_at timestamptz NOT NULL DEFAULT now(),
    channel text NOT NULL CHECK (channel IN ('FILE', 'PICTURE', 'PHONE')),
    outcome text NOT NULL CHECK (outcome IN ('ACCEPTED', 'REPEATED', 'CONFLICTING', 'REJECTED')),
    -- Null if it cannot be believed.
    device integer,
    reason text,
    digest bytea NOT NULL CHECK (length(digest) = 32),
    new_entries integer NOT NULL DEFAULT 0,
    repeated_entries integer NOT NULL DEFAULT 0,
    new_refusals integer NOT NULL DEFAULT 0
);
CREATE INDEX submission_by_event ON submission (event_id, id);

-- The digest is part of the key, so that two entries that claim one place are both kept.
CREATE TABLE journal_entry (
    event_id uuid NOT NULL REFERENCES event,
    device integer NOT NULL,
    sequence bigint NOT NULL CHECK (sequence >= 1),
    digest bytea NOT NULL CHECK (length(digest) = 32),
    previous_digest bytea NOT NULL CHECK (length(previous_digest) = 32),
    kind smallint NOT NULL,
    operation_id bytea NOT NULL CHECK (length(operation_id) = 32),
    body bytea NOT NULL,
    submission_id bigint NOT NULL REFERENCES submission,
    PRIMARY KEY (event_id, device, sequence, digest)
);

CREATE TABLE final_head (
    event_id uuid NOT NULL REFERENCES event,
    device integer NOT NULL,
    sequence bigint NOT NULL,
    digest bytea NOT NULL CHECK (length(digest) = 32),
    envelope bytea NOT NULL,
    submission_id bigint NOT NULL REFERENCES submission,
    PRIMARY KEY (event_id, device, sequence, digest)
);

-- What phones say about tickets that they did not let in. No chain protects it.
CREATE TABLE refused_scan (
    event_id uuid NOT NULL REFERENCES event,
    device integer NOT NULL,
    number bigint NOT NULL CHECK (number >= 1),
    after_sequence bigint NOT NULL,
    reason text NOT NULL,
    ticket bigint,
    submission_id bigint NOT NULL REFERENCES submission
);
-- Two different reports with one number are both kept, as with journal entries.
CREATE UNIQUE INDEX refused_scan_once
    ON refused_scan (event_id, device, number, after_sequence, reason, COALESCE(ticket, 0));

-- Each time that somebody has concluded an event, on what evidence and with which result. If later
-- evidence takes the ground from under it, that is added once. Nothing is ever taken away.
CREATE TABLE conclusion (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id uuid NOT NULL REFERENCES event,
    at timestamptz NOT NULL DEFAULT now(),
    organizer_id bigint NOT NULL REFERENCES organizer,
    evidence_revision bigint NOT NULL,
    admitted integer NOT NULL,
    ended_at timestamptz,
    ended_by text,
    ended_status text,
    CHECK ((ended_at IS NULL) = (ended_by IS NULL) AND (ended_at IS NULL) = (ended_status IS NULL))
);
CREATE INDEX conclusion_by_event ON conclusion (event_id, id);

CREATE TABLE incident (
    event_id uuid NOT NULL REFERENCES event,
    key text NOT NULL,
    kind text NOT NULL,
    state text NOT NULL CHECK (state IN ('OPEN', 'CLEARED')),
    content jsonb NOT NULL,
    PRIMARY KEY (event_id, key)
);

-- What happened to an event and to its incidents, in the order in which this server noticed it.
CREATE TABLE history (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id uuid NOT NULL REFERENCES event ON DELETE CASCADE,
    incident_key text,
    at timestamptz NOT NULL DEFAULT now(),
    what text NOT NULL,
    evidence_revision bigint NOT NULL,
    organizer_id bigint REFERENCES organizer,
    note text CHECK (length(note) <= 2000)
);
CREATE INDEX history_by_event ON history (event_id, id);

-- The server never attempts any of the following. These make sure that nothing else can.

CREATE FUNCTION refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% cannot be changed or removed', TG_TABLE_NAME USING ERRCODE = 'restrict_violation';
END $$;

CREATE TRIGGER evidence_is_kept BEFORE UPDATE OR DELETE ON journal_entry
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
CREATE TRIGGER evidence_is_kept BEFORE UPDATE OR DELETE ON final_head
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
CREATE TRIGGER evidence_is_kept BEFORE UPDATE OR DELETE ON refused_scan
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
CREATE TRIGGER uploads_are_kept BEFORE UPDATE OR DELETE ON submission
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
CREATE TRIGGER tickets_are_issued_once BEFORE UPDATE OR DELETE ON ticket
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
CREATE TRIGGER history_is_not_rewritten BEFORE UPDATE ON history
    FOR EACH ROW EXECUTE FUNCTION refuse_change();

-- Only a draft can be discarded, and its history with it.
CREATE FUNCTION keep_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM event WHERE id = OLD.event_id AND manifest IS NOT NULL) THEN
        RAISE EXCEPTION '% cannot be changed or removed', TG_TABLE_NAME USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN OLD;
END $$;
CREATE TRIGGER history_is_kept BEFORE DELETE ON history
    FOR EACH ROW EXECUTE FUNCTION keep_history();
CREATE TRIGGER incidents_are_kept BEFORE DELETE ON incident
    FOR EACH ROW EXECUTE FUNCTION keep_history();

CREATE FUNCTION keep_conclusion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' OR OLD.ended_at IS NOT NULL
            OR (NEW.id, NEW.event_id, NEW.at, NEW.organizer_id, NEW.evidence_revision, NEW.admitted)
                IS DISTINCT FROM
                (OLD.id, OLD.event_id, OLD.at, OLD.organizer_id, OLD.evidence_revision, OLD.admitted) THEN
        RAISE EXCEPTION 'a conclusion cannot be changed or removed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER conclusions_are_kept BEFORE UPDATE OR DELETE ON conclusion
    FOR EACH ROW EXECUTE FUNCTION keep_conclusion();

CREATE FUNCTION keep_sealed_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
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
CREATE TRIGGER sealed_events_stay BEFORE UPDATE OR DELETE ON event
    FOR EACH ROW EXECUTE FUNCTION keep_sealed_event();

CREATE FUNCTION keep_sealed_plan() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM event WHERE id = COALESCE(OLD.event_id, NEW.event_id) AND manifest IS NOT NULL)
            AND NOT (TG_TABLE_NAME = 'phone' AND TG_OP = 'UPDATE'
                AND to_jsonb(NEW) - 'heard_at' = to_jsonb(OLD) - 'heard_at') THEN
        RAISE EXCEPTION 'a sealed event cannot be changed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER sealed_phones_stay BEFORE INSERT OR UPDATE OR DELETE ON phone
    FOR EACH ROW EXECUTE FUNCTION keep_sealed_plan();
CREATE TRIGGER sealed_lanes_stay BEFORE INSERT OR UPDATE OR DELETE ON lane
    FOR EACH ROW EXECUTE FUNCTION keep_sealed_plan();
