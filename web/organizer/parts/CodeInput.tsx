import { useCallback, useEffect, useRef, useState } from 'react';
import { Icon } from '../../src/components/Icon.tsx';
import { Refusal } from '../api.ts';
import styles from '../workspace.module.css';
import { problemText } from '../words.ts';
import { Problem } from './Parts.tsx';

const PICTURES_PER_SECOND = 2;

/**
 * Takes files, or pictures of a code from this computer's camera. What is in them is for the service to
 * say. It answers NO_CODE_FOUND as long as there is nothing in front of the camera.
 *
 * @param send resolves with what to say about it
 */
export function CodeInput({
  what,
  accept,
  multiple = false,
  send,
}: {
  what: string;
  accept: string;
  multiple?: boolean;
  send: (content: Blob) => Promise<string>;
}) {
  const input = useRef<HTMLInputElement>(null);
  const [isOver, setOver] = useState(false);
  const [isSending, setSending] = useState(false);
  const [hasCamera, setCamera] = useState(false);
  const [said, setSaid] = useState<readonly string[]>([]);
  const [problem, setProblem] = useState<string | null>(null);

  const sendAll = async (files: readonly File[]) => {
    if (files.length === 0) {
      return;
    }
    setSending(true);
    setProblem(null);
    setSaid([]);
    for (const file of files) {
      try {
        const answer = await send(file);
        setSaid((before) => [...before, files.length > 1 ? `${file.name}: ${answer}` : answer]);
      } catch (error) {
        const text = problemText(error);
        setProblem(files.length > 1 ? `${file.name}: ${text}` : text);
      }
    }
    setSending(false);
  };

  return (
    <div className={styles.codeInput}>
      <div
        className={styles.drop}
        data-over={isOver}
        onDragOver={(event) => {
          event.preventDefault();
          setOver(true);
        }}
        onDragLeave={() => {
          setOver(false);
        }}
        onDrop={(event) => {
          event.preventDefault();
          setOver(false);
          void sendAll([...event.dataTransfer.files].slice(0, multiple ? undefined : 1));
        }}
      >
        <p>{what}</p>
        <div className={styles.buttons}>
          <button
            type="button"
            className="primary"
            disabled={isSending}
            onClick={() => input.current?.click()}
          >
            {multiple ? 'Choose files' : 'Choose a picture'}
          </button>
          <button
            type="button"
            aria-pressed={hasCamera}
            onClick={() => {
              setCamera(!hasCamera);
              setProblem(null);
            }}
          >
            {hasCamera ? 'Stop the camera' : 'Use the camera'}
          </button>
        </div>
        <input
          ref={input}
          type="file"
          hidden
          accept={accept}
          multiple={multiple}
          aria-label={what}
          onChange={(event) => {
            const files = [...(event.target.files ?? [])];
            // The same file can be chosen again.
            event.target.value = '';
            void sendAll(files);
          }}
        />
      </div>
      {hasCamera && (
        <Camera
          send={send}
          onRead={(answer) => {
            setSaid([answer]);
            setProblem(null);
            setCamera(false);
          }}
          onProblem={setProblem}
        />
      )}
      <Problem text={problem} />
      <ul role="status" className={styles.said}>
        {isSending && <li>One moment.</li>}
        {said.map((text, i) => (
          <li key={i}>
            <Icon name="evidence" />
            {text}
          </li>
        ))}
      </ul>
    </div>
  );
}

/** Pictures go to the organizer's own service and are not kept there. */
function Camera({
  send,
  onRead,
  onProblem,
}: {
  send: (content: Blob) => Promise<string>;
  onRead: (answer: string) => void;
  onProblem: (problem: string) => void;
}) {
  const video = useRef<HTMLVideoElement>(null);
  const latest = useRef({ send, onRead, onProblem });
  useEffect(() => {
    latest.current = { send, onRead, onProblem };
  });
  const look = useCallback(async (): Promise<boolean> => {
    const source = video.current;
    if (source === null || source.videoWidth === 0) {
      return false;
    }
    const canvas = document.createElement('canvas');
    canvas.width = source.videoWidth;
    canvas.height = source.videoHeight;
    canvas.getContext('2d')?.drawImage(source, 0, 0);
    const picture = await new Promise<Blob | null>((resolve) => {
      canvas.toBlob(resolve, 'image/png');
    });
    if (picture === null) {
      return false;
    }
    try {
      latest.current.onRead(await latest.current.send(picture));
      return true;
    } catch (error) {
      if (!(error instanceof Refusal && error.code === 'NO_CODE_FOUND')) {
        latest.current.onProblem(problemText(error));
      }
      return false;
    }
  }, []);
  useEffect(() => {
    const over = new AbortController();
    let stream: MediaStream | null = null;
    void (async () => {
      try {
        stream = await navigator.mediaDevices.getUserMedia({
          video: { width: { ideal: 1920 }, facingMode: 'environment' },
        });
        // The page may have changed while somebody was asked for permission.
        const target = video.current;
        if (target === null) {
          stream.getTracks().forEach((track) => {
            track.stop();
          });
          return;
        }
        target.srcObject = stream;
        await target.play();
        let isRead = false;
        while (!over.signal.aborted && !isRead) {
          isRead = await look();
          await new Promise((resolve) => setTimeout(resolve, 1_000 / PICTURES_PER_SECOND));
        }
      } catch {
        latest.current.onProblem('The camera cannot be used. Choose a picture instead.');
      }
    })();
    return () => {
      over.abort();
      stream?.getTracks().forEach((track) => {
        track.stop();
      });
    };
  }, [look]);
  return <video ref={video} className={styles.camera} muted playsInline aria-label="Camera" />;
}
