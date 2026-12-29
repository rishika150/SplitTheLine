import { useRef, useSyncExternalStore } from 'react';
import { Frame } from './components/Frame.tsx';
import { ScanBoard } from './components/ScanBoard.tsx';
import { handover } from './sandbox/handover.ts';
import type { Sandbox } from './sandbox/store.ts';

export function SandboxPage({ sandbox }: { sandbox: Sandbox }) {
  const state = useSyncExternalStore(sandbox.subscribe, sandbox.getState);
  const help = useRef<HTMLDialogElement>(null);
  const { now, run } = state;
  const battery = now?.view.scanners.find(({ name }) => name === 'A')?.simulatedBattery ?? null;
  return (
    <Frame
      sandbox={sandbox}
      state={state}
      help={help}
      title="Scanner handover"
      intro={
        <>
          Scanner A is {battery === null ? 'running low' : `at ${battery}%`}. Move its lane to E without
          letting a ticket through twice.
        </>
      }
      links={[
        { page: 'story', name: 'Guided story' },
        // Whoever has done something here may want to do more.
        ...(run === null ? [] : [{ page: 'entrance', name: 'Whole entrance' } as const]),
      ]}
    >
      <ScanBoard
        state={state}
        onAct={(action) => void sandbox.act(action)}
        onExperiment={(point, failure) =>
          void sandbox.experiment({
            point,
            leg: now === null ? 1 : handover(now).leg,
            failure: failure.make,
          })
        }
        onRestart={() => void sandbox.restart()}
        onGoOn={() => void sandbox.goOnFromHere()}
        onLook={(step) => void sandbox.look(step)}
        onHelp={() => {
          help.current?.showModal();
        }}
      />
    </Frame>
  );
}
