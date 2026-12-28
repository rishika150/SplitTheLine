import type { SimulatorApi } from '../api/client.ts';
import type { ObserverView, ScannerView, ServerView, TraceEntry } from '../api/types.ts';

export type Perspective = 'observer' | 'A' | 'E' | 'server';

/**
 * What one perspective has at the end of one milestone, exactly as the server gives it. There is one
 * type for each kind, so nothing that belongs to the observer can be at hand in another one.
 */
export type Scene =
  | { kind: 'observer'; view: ObserverView; events: readonly TraceEntry[] }
  | { kind: 'scanner'; view: ScannerView; events: readonly TraceEntry[] }
  | { kind: 'server'; view: ServerView };

/** @param after the step at which the milestone before ended */
export async function loadScene(
  api: SimulatorApi,
  run: string,
  perspective: Perspective,
  step: number,
  after: number,
): Promise<Scene> {
  const recent = (events: readonly TraceEntry[]) => events.filter((event) => event.step > after);
  if (perspective === 'observer') {
    const [view, events] = await Promise.all([
      api.observer(run, step),
      api.observerTrace(run, step),
    ]);
    return { kind: 'observer', view, events: recent(events) };
  }
  if (perspective === 'server') {
    return { kind: 'server', view: await api.server(run, step) };
  }
  const view = await api.scanner(run, perspective, step);
  return { kind: 'scanner', view, events: recent(view.answers) };
}
