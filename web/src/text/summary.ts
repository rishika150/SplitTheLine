import type { Scene } from '../story/scenes.ts';
import { STORY_GROUP, count, named, sentence } from './words.ts';

export interface Summary {
  readonly tickets: string;
  /** "Unknown" and "none" are different things, and are said differently. */
  readonly used: string;
  readonly connection: string;
}

export function summary(scene: Scene): Summary {
  const group = scene.view.event.groups.find(({ label }) => label === STORY_GROUP);
  return {
    tickets: group === undefined ? '' : `Tickets ${group.firstTicket}–${group.lastTicket}`,
    ...rest(scene),
  };
}

function rest(scene: Scene): Pick<Summary, 'used' | 'connection'> {
  switch (scene.kind) {
    case 'observer': {
      const used = scene.view.groups.find(({ label }) => label === STORY_GROUP);
      const cut = scene.view.scanners.filter(({ connected }) => !connected);
      return {
        used: `${used?.admittedTickets.length ?? 0} used`,
        connection:
          cut.length === 0 ? 'All online' : `${sentence(cut.map(({ name }) => name))} offline`,
      };
    }
    case 'scanner': {
      const used = named(scene.view.groups, STORY_GROUP)?.usedTickets ?? null;
      return {
        used: used === null ? 'Usage unknown' : `${used.length} known used`,
        connection: scene.view.connected ? 'Online' : 'Offline',
      };
    }
    case 'server': {
      const { evidence, admissions, coverage } = scene.view;
      const journals = evidence.filter(({ state }) => state === 'FINAL').length;
      const known = admissions.filter(({ group }) => group === STORY_GROUP).length;
      return {
        used:
          journals === 0
            ? 'Usage unknown'
            : `${known} reported${coverage.complete ? '' : ' so far'}`,
        connection: `${journals} of ${count(evidence.length, 'journal')}`,
      };
    }
  }
}
