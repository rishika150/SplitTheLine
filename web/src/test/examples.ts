/** Responses that the server's own tests compare with the running server. */
import advance from '../../../docs/examples/advance-to-first-scan.json';
import completed from '../../../docs/examples/completed-observer.json';
import created from '../../../docs/examples/create-guided-run.json';
import observer from '../../../docs/examples/lost-receipt-observer.json';
import scannerA from '../../../docs/examples/lost-receipt-scanner-A.json';
import scannerE from '../../../docs/examples/lost-receipt-scanner-E.json';
import server from '../../../docs/examples/lost-receipt-server.json';
import trace from '../../../docs/examples/lost-receipt-trace-of-A.json';
import stale from '../../../docs/examples/stale-command.json';
import {
  apiError,
  commandView,
  observerView,
  runView,
  scannerView,
  serverView,
  traceView,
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
  trace: traceView(trace.response, 'trace'),
  stale: apiError(stale.response, 'error'),
};
