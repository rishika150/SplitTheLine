/** Responses that the server's own tests compare with the running server. */
import actions from '../../../docs/examples/actions.json';
import advance from '../../../docs/examples/advance-to-first-scan.json';
import copied from '../../../docs/examples/copy-in-transit.json';
import completed from '../../../docs/examples/completed-observer.json';
import created from '../../../docs/examples/create-guided-run.json';
import observer from '../../../docs/examples/lost-receipt-observer.json';
import scannerA from '../../../docs/examples/lost-receipt-scanner-A.json';
import scannerE from '../../../docs/examples/lost-receipt-scanner-E.json';
import server from '../../../docs/examples/lost-receipt-server.json';
import trace from '../../../docs/examples/lost-receipt-trace-of-A.json';
import stopped from '../../../docs/examples/stopped-for-good-observer.json';
import stale from '../../../docs/examples/stale-command.json';
import {
  actionsView,
  apiError,
  commandView,
  localTraceView,
  observerView,
  runView,
  scannerView,
  serverView,
} from '../api/types.ts';

export const raw = { advance, completed, created, observer, scannerA, scannerE, server, trace, stale };

export const examples = {
  created: runView(created.response, 'run'),
  advance: commandView(advance.response, 'command'),
  observer: observerView(observer.response, 'observer'),
  completed: observerView(completed.response, 'completed'),
  scannerA: scannerView(scannerA.response, 'A'),
  scannerE: scannerView(scannerE.response, 'E'),
  server: serverView(server.response, 'server'),
  traceOfA: localTraceView(trace.response, 'trace'),
  copied: runView(copied.response, 'copied'),
  stopped: observerView(stopped.response, 'stopped'),
  actions: actionsView(actions.response, 'actions'),
  stale: apiError(stale.response, 'error'),
};
