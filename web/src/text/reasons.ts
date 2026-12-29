/** Why an engine refused something, in words for people. The names are the engine's own. */
const REASONS: Readonly<Record<string, string>> = {
  // Outcomes
  ALREADY_ADMITTED: 'This ticket was used before.',
  WRONG_GROUP: 'The ticket belongs to a lane that this scanner never had.',
  TRANSFER_PENDING: 'The lane is on its way, or was given away.',
  AUTHORITY_TRANSFERRED: 'The lane was given away for good.',
  EVENT_NOT_OPEN: 'The event has not begun at this scanner.',
  EVENT_CLOSED: 'This scanner has finished the event.',
  REQUEST_OUTSTANDING: 'It has asked for a lane that may already be on its way, so it has to stay.',
  NOT_FOR_THIS_DEVICE: 'It is meant for another scanner.',
  NOT_HOLDER: 'This scanner does not have the lane, so it cannot release it.',
  NOT_ELIGIBLE: 'Only a spare can ask, and only a scanner that could ever have the lane.',
  PRIOR_HOLDER: 'It has had this lane before, and a lane never comes back.',
  TRANSFER_LIMIT_REACHED: 'The lane has been handed over as often as it can be.',
  NOT_REQUESTED: 'This scanner has not asked for the lane.',
  WRONG_NONCE: 'It does not answer the request that this scanner has made.',
  CONFLICTING_GRANT: 'It contradicts the handover code that was accepted before.',
  UNKNOWN_GRANT: 'It confirms a handover that this scanner never made.',
  STORAGE_FAILURE: 'It could not be written down, so nothing has happened.',
  OUTCOME_UNCERTAIN: 'It may have been written down. A supervisor has to check.',
  SIGNING_FAILED: 'The scanner could not sign it, so nothing has happened.',
  // What exactly is wrong with a record
  BAD_SIGNATURE: 'The signature does not belong to what it says.',
  BAD_SIGNATURE_ENCODING: 'What stands in the place of the signature is none.',
  WRONG_MANIFEST: 'It belongs to another event.',
  UNKNOWN_DEVICE: 'It names a device that was never enrolled.',
  INELIGIBLE_DEVICE: 'It comes from a scanner that is not a spare.',
  WRONG_SOURCE: 'It does not come from the scanner that had the lane.',
  WRONG_RECIPIENT: 'It is meant for another scanner.',
  REPEATED_HOLDER: 'The lane would come back to a scanner that had it before.',
  USED_BIT_CLEARED: 'It has forgotten tickets that were used.',
  BAD_PARENT: 'It does not continue the handover before it.',
  BAD_HOP: 'It counts the handovers wrongly.',
  BAD_LENGTH: 'It is incomplete.',
  BAD_COUNT: 'It is incomplete.',
  BAD_TYPE: 'It is another kind of record.',
  BAD_VERSION: 'It has a format that is not known here.',
  BAD_TICKET_NUMBER: 'There is no ticket with this number.',
};

/** @param reason more exact than the outcome, if there is one */
export const explain = (outcome: string | null, reason: string | null = null): string =>
  (reason !== null ? REASONS[reason] : undefined) ??
  (outcome !== null ? REASONS[outcome] : undefined) ??
  'It was not accepted.';

interface Forged {
  /** What it is, in a list. */
  readonly label: string;
  /** What somebody would hope for. */
  readonly aim: string;
}

/** The prepared records that are not genuine. */
const FORGERIES: Readonly<Record<string, Forged>> = {
  TICKET_CHANGED_NUMBER: {
    label: 'Ticket with a changed number',
    aim: 'A genuine ticket with another number written on it.',
  },
  TICKET_HOMEMADE: {
    label: 'Homemade ticket',
    aim: 'Complete in every detail, but not signed by the organizer.',
  },
  TICKET_OTHER_EVENT: {
    label: 'Ticket of another event',
    aim: 'A genuine ticket, for somewhere else.',
  },
  TICKET_CUT_SHORT: { label: 'Half a ticket', aim: 'A code of which only a part can be read.' },
  REQUEST_SIGNED_BY_ANOTHER: {
    label: 'Request in another spare’s name',
    aim: 'It names one spare, and the other one has signed it.',
  },
  REQUEST_UNKNOWN_DEVICE: {
    label: 'Request of an unknown device',
    aim: 'It comes from a device that was never enrolled.',
  },
  REQUEST_NOT_A_SPARE: {
    label: 'Request of an ordinary scanner',
    aim: 'It is properly signed, by a scanner that may not take lanes over.',
  },
  REQUEST_OTHER_EVENT: {
    label: 'Request of another event',
    aim: 'It is properly signed, for somewhere else.',
  },
  GRANT_CHANGED_TICKETS: {
    label: 'Handover code with other used tickets',
    aim: 'The genuine code, changed so that used tickets look unused.',
  },
  GRANT_SIGNED_BY_ANOTHER: {
    label: 'Handover code signed by another scanner',
    aim: 'Somebody gives away a lane that is not theirs.',
  },
  GRANT_NOT_ASKED_FOR: {
    label: 'Handover code that nobody asked for',
    aim: 'It has a good signature, and answers no request.',
  },
  GRANT_WITHOUT_HISTORY: {
    label: 'Handover code without its history',
    aim: 'A spare hands on a lane, and does not show how it got it.',
  },
  GRANT_OTHER_EVENT: {
    label: 'Handover code of another event',
    aim: 'It is properly signed, for somewhere else.',
  },
  GRANT_IS_A_TICKET: {
    label: 'Ticket instead of a handover code',
    aim: 'A genuine record, held out where another kind is expected.',
  },
  RECEIPT_SIGNED_BY_ANOTHER: {
    label: 'Receipt signed by another scanner',
    aim: 'Somebody confirms a handover that went to a different scanner.',
  },
  RECEIPT_UNKNOWN_GRANT: {
    label: 'Receipt for a handover that never was',
    aim: 'It has a good signature, and confirms something that did not happen.',
  },
  RECEIPT_OTHER_EVENT: {
    label: 'Receipt of another event',
    aim: 'It is properly signed, for somewhere else.',
  },
};

export const forgeryText = (name: string): Forged =>
  FORGERIES[name] ?? { label: 'A record that is not genuine', aim: 'It was prepared for this.' };

/** What is wrong with it, for whoever it names, by the protocol's own check. */
export const problemText = (problem: string | null): string =>
  problem === null ? 'The check accepts it.' : explain(null, problem);
