import { useEffect, useRef, useSyncExternalStore } from 'react';
import { Entrance } from './components/Entrance.tsx';
import { Frame } from './components/Frame.tsx';
import type { Sandbox } from './sandbox/store.ts';

/** The same run as on the board, with everything that there is in it. */
export default function EntrancePage({ sandbox }: { sandbox: Sandbox }) {
  const state = useSyncExternalStore(sandbox.subscribe, sandbox.getState);
  const help = useRef<HTMLDialogElement>(null);
  const { now, run, loading, settling, problem } = state;
  const ready = now !== null && run === null && !loading && !settling && problem === null;
  useEffect(() => {
    if (ready) {
      void sandbox.begin();
    }
  }, [ready, sandbox]);
  return (
    <Frame
      sandbox={sandbox}
      state={state}
      help={help}
      title="The whole entrance"
      intro="Six scanners, eight lanes, 1,000 tickets. Do anything, in any order."
      everybody
      links={[
        { page: 'board', name: 'Back to the board' },
        { page: 'recorded', name: 'Recorded' },
      ]}
    >
      <Entrance
        state={state}
        onAct={(action) => void sandbox.act(action)}
        onGoOn={() => void sandbox.goOnFromHere()}
        onLook={(step) => void sandbox.look(step)}
      />
    </Frame>
  );
}
