-- One database holds one device's records for one event.

CREATE TABLE enrollment (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    device INTEGER NOT NULL,
    manifest BLOB NOT NULL,
    phase TEXT NOT NULL CHECK (phase IN ('READY', 'OPEN', 'CLOSED')),
    final_head BLOB,
    CHECK ((phase = 'CLOSED') = (final_head IS NOT NULL))
) STRICT;

CREATE TABLE journal (
    sequence INTEGER PRIMARY KEY CHECK (sequence >= 1),
    previous_digest BLOB NOT NULL CHECK (length(previous_digest) = 32),
    kind INTEGER NOT NULL,
    operation_id BLOB NOT NULL CHECK (length(operation_id) = 32),
    body BLOB NOT NULL,
    digest BLOB NOT NULL UNIQUE CHECK (length(digest) = 32),
    UNIQUE (kind, operation_id)
) STRICT;

CREATE TABLE holding (
    ticket_group INTEGER PRIMARY KEY,
    live INTEGER NOT NULL CHECK (live IN (0, 1)),
    used BLOB NOT NULL CHECK (length(used) = 16),
    version INTEGER NOT NULL CHECK (version >= 1)
) STRICT;

CREATE TABLE admission (
    ticket INTEGER PRIMARY KEY,
    sequence INTEGER NOT NULL UNIQUE REFERENCES journal (sequence)
) STRICT;

CREATE TABLE request (
    ticket_group INTEGER NOT NULL,
    source INTEGER NOT NULL,
    nonce BLOB NOT NULL UNIQUE CHECK (length(nonce) = 16),
    envelope BLOB NOT NULL,
    PRIMARY KEY (ticket_group, source)
) STRICT;

CREATE TABLE outgoing_grant (
    ticket_group INTEGER PRIMARY KEY REFERENCES holding (ticket_group),
    grant_id BLOB NOT NULL UNIQUE CHECK (length(grant_id) = 32),
    envelope BLOB NOT NULL,
    receipt BLOB
) STRICT;

CREATE TABLE incoming_grant (
    ticket_group INTEGER PRIMARY KEY REFERENCES holding (ticket_group),
    grant_id BLOB NOT NULL UNIQUE CHECK (length(grant_id) = 32),
    envelope BLOB NOT NULL,
    receipt BLOB NOT NULL
) STRICT;

-- The engine never attempts any of the following. These make sure that nothing else can.

CREATE TRIGGER journal_entries_never_change BEFORE UPDATE ON journal
BEGIN SELECT RAISE(ABORT, 'a journal entry cannot change'); END;

CREATE TRIGGER journal_entries_are_never_removed BEFORE DELETE ON journal
BEGIN SELECT RAISE(ABORT, 'a journal entry cannot be removed'); END;

CREATE TRIGGER a_group_given_up_stays_given_up BEFORE UPDATE ON holding WHEN OLD.live = 0
BEGIN SELECT RAISE(ABORT, 'the group was given up'); END;

CREATE TRIGGER holdings_are_never_removed BEFORE DELETE ON holding
BEGIN SELECT RAISE(ABORT, 'a holding cannot be removed'); END;

CREATE TRIGGER a_grant_is_fixed_and_acknowledged_once BEFORE UPDATE ON outgoing_grant
WHEN OLD.receipt IS NOT NULL OR NEW.envelope IS NOT OLD.envelope
BEGIN SELECT RAISE(ABORT, 'a grant cannot change'); END;

CREATE TRIGGER grants_are_never_removed BEFORE DELETE ON outgoing_grant
BEGIN SELECT RAISE(ABORT, 'a grant cannot be removed'); END;

CREATE TRIGGER admissions_never_change BEFORE UPDATE ON admission
BEGIN SELECT RAISE(ABORT, 'an admission cannot change'); END;

CREATE TRIGGER admissions_are_never_removed BEFORE DELETE ON admission
BEGIN SELECT RAISE(ABORT, 'an admission cannot be removed'); END;

CREATE TRIGGER a_closed_event_stays_closed BEFORE UPDATE ON enrollment WHEN OLD.phase = 'CLOSED'
BEGIN SELECT RAISE(ABORT, 'the event is closed'); END;
