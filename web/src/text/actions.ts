import type { ActionView, ObserverView } from '../api/types.ts';
import { nameOf } from '../sandbox/moves.ts';
import { forgeryText } from './reasons.ts';

/** An action in words, for a list of what was done. */
export function actionText(action: ActionView, view: ObserverView): string {
  const { type, message, to, actions } = action;
  const scanner = action.scanner ?? '';
  const code = view.messages.find(({ id }) => id === message);
  const named = code === undefined ? 'the code' : `the ${nameOf(code)} for ${code.group}`;
  switch (type) {
    case 'SCAN':
      return `Scan ${action.ticket ?? ''} at ${scanner}`;
    case 'REQUEST_TRANSFER':
      return `${scanner} asks ${action.from ?? ''} for ${action.group ?? ''}`;
    case 'COMMIT_TRANSFER':
      return `${scanner} releases ${code?.group ?? 'the lane'} to ${code?.from ?? 'the spare'}`;
    case 'DELIVER':
      return `${to ?? code?.to ?? 'A scanner'} reads ${named}`;
    case 'SHOW_FORGED':
      return `${scanner} is shown: ${forgeryText(action.forgery ?? '').label.toLowerCase()}`;
    case 'DROP':
      return `Nobody reads ${named}`;
    case 'DELAY':
      return `${capital(named)} is read ${actions ?? 'some'} actions later`;
    case 'RESTART':
      return `Restart ${scanner}`;
    case 'POWER_OFF':
      return `Switch ${scanner} off`;
    case 'POWER_ON':
      return `Switch ${scanner} on`;
    case 'LOSE':
      return `Lose ${scanner} for good`;
    case 'DISCONNECT':
      return `Disconnect ${scanner} from the server`;
    case 'RECONNECT':
      return `Connect ${scanner} to the server`;
    case 'CLOSE':
      return `${scanner} finishes the event`;
    case 'UPLOAD':
      return `${scanner} sends its journal`;
    default:
      return 'Another action';
  }
}

const capital = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);
