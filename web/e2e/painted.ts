import type { Page } from '@playwright/test';

/**
 * What a visitor sees at this moment, and not what the page's text is: only what is not transparent,
 * together with the words that are drawn and are no text.
 */
export interface Painted {
  readonly title: string;
  readonly label: string;
  readonly body: string;
  readonly results: string;
  readonly a: string;
  readonly e: string;
  readonly lines: string;
  readonly summary: string;
}

export const painted = (page: Page): Promise<Painted> =>
  page.evaluate(() => {
    const visible = (element: Element | null): boolean => {
      for (let one = element; one !== null; one = one.parentElement) {
        const { opacity, visibility, display } = getComputedStyle(one);
        if (Number(opacity) < 0.01 || visibility === 'hidden' || display === 'none') {
          return false;
        }
      }
      return true;
    };
    const words = (selector: string) => {
      const found: string[] = [];
      document.querySelectorAll(selector).forEach((root) => {
        const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT);
        for (let node = walker.nextNode(); node !== null; node = walker.nextNode()) {
          const drawn = node instanceof HTMLElement ? node.dataset['was'] : undefined;
          const text = node instanceof Text ? node.data : drawn;
          const where = node instanceof Element ? node : node.parentElement;
          if (text !== undefined && text.trim() !== '' && visible(where)) {
            found.push(text.trim());
          }
        }
      });
      return found.join(' ').replaceAll('\u00a0', ' ').replace(/\s+/g, ' ');
    };
    const panel = '[aria-label="What is happening"]';
    return {
      title: words(`${panel} h2`),
      label: words(`${panel} p[class*=_label_]`),
      body: words(`${panel} [data-body]`),
      results: words(`${panel} dl`),
      a: words('[data-tint=lavender] [class*=info]'),
      e: words('[data-tint=apricot] [class*=info]'),
      lines: words('[data-row]'),
      summary: words('[class*=_summary_]'),
    };
  });

type Rule = readonly [says: keyof Painted, words: RegExp, needs: (seen: Painted) => boolean];

const either = (one: RegExp, seen: Painted) => one.test(seen.a) || one.test(seen.e);

/** Whatever is claimed somewhere on the page has to be there to be seen at the same time. */
const RULES: readonly Rule[] = [
  // The observer
  ['title', /battery/, ({ a, e }) => /Lane active · Blue 02/.test(a) && /Standing by/.test(e)],
  ['title', /145 is admitted/, ({ a, summary }) => /145 (admitted|as used)/.test(a) && / 1 used/.test(summary)],
  ['title', /Nobody can scan/, (seen) => !either(/Lane active/, seen) && /Locked/.test(seen.a)],
  ['title', /E takes the lane/, ({ a, e }) => /Locked/.test(a) && /Lane active · Blue 02/.test(e)],
  ['title', /Should A reopen/, ({ a, e, lines }) => /Locked/.test(a) && /Lane active · Blue 02/.test(e) && /Receipt lost/.test(lines)],
  ['title', /Only E admits 146/, ({ e, summary }) => /146 (admitted|as used)/.test(e) && / 2 used/.test(summary)],
  ['title', /A has its answer/, ({ a, lines }) => /Receipt saved/.test(a) && /Receipt received/.test(lines)],
  ['title', /tickets admitted/, ({ a, e }) => /Closed/.test(a) && /Closed/.test(e)],
  ['body', /only because/, ({ e }) => /145 refused, not its group/.test(e) || /Waiting for the code/.test(e)],
  ['body', /Then it asks/, ({ e }) => /Asked for Blue 02/.test(e)],
  ['body', /signed receipt to show/, ({ lines }) => /Receipt ready/.test(lines)],
  ['body', /does not unlock/, ({ a }) => /Restarted|No receipt yet/.test(a) && /Locked/.test(a)],
  ['body', /answers its old code/, ({ lines }) => /Handover shown again/.test(lines)],
  ['body', /146 stays used/, ({ e }) => /146 refused, already used|146 as used/.test(e)],
  ['body', /No journal yet/, (seen) => !either(/Journal uploaded/, seen)],
  ['body', /1 of 6 journals/, ({ a, e }) => /Journal uploaded/.test(e) && !/Journal uploaded/.test(a)],
  ['body', /complete now/, ({ a, e }) => /Journal uploaded/.test(a) && /Journal uploaded/.test(e)],
  ['body', /^Right/, ({ a, lines, title }) => /Locked/.test(a) && /Receipt lost/.test(lines) && /Should A/.test(title)],
  ['results', /Admissions/, ({ title, label }) => /tickets? admitted/.test(title) && /observer saw/.test(label)],
  // Between two texts there is none for a moment, but never one about something else.
  ['label', /What the server has/, ({ body }) => /journal|^$/.test(body)],
  ['summary', /All online/, ({ title }) => !/battery|Nobody/.test(title)],
  // One scanner
  ['title', /^I hold/, (seen) => either(/Lane active · Blue 02/, seen)],
  ['title', /^I asked/, ({ e }) => /Asked for Blue 02/.test(e)],
  ['title', /^Standing by/, ({ e }) => /Standing by/.test(e)],
  ['title', /^No receipt yet/, ({ a }) => /Locked/.test(a) && /No receipt yet/.test(a)],
  ['title', /^Blue 02 has arrived/, ({ a, e }) => /Receipt saved/.test(a) && /Received Blue 02/.test(e)],
  ['title', /^Closed/, (seen) => either(/Closed/, seen)],
  // The server
  ['title', /^Waiting for uploads/, ({ summary }) => /0 of 6 journals/.test(summary)],
  ['title', /^Some journals/, ({ summary, a, e }) => /1 of 6 journals/.test(summary) && /Unknown/.test(a) && /Journal complete/.test(e)],
  ['title', /^All journals/, ({ summary, a, e }) => /6 of 6 journals/.test(summary) && /complete/.test(a) && /complete/.test(e)],
];

/** Everything in this moment that contradicts something else in it. */
export function contradictions(seen: Painted): string[] {
  const found = RULES.filter(([says, words, needs]) => words.test(seen[says]) && !needs(seen)).map(
    ([says, words]) => `${says} says ${words.source}`,
  );
  if (/Lane active/.test(seen.a) && /Lane active/.test(seen.e)) {
    found.push('both scanners can admit');
  }
  // The other way round: the story must not go on telling what the panels have left behind.
  if (/Nobody|Ticket 145 is admitted/.test(seen.title) && /Lane active · Blue 02/.test(seen.e)) {
    found.push('E has the lane, and the story does not know it');
  }
  if (/145 is admitted|battery|^I hold/.test(seen.title) && /Locked/.test(seen.a)) {
    found.push('A is locked, and the story does not know it');
  }
  if (/journals agree/.test(seen.body) && !/All (six )?journals|signatures/.test(seen.body)) {
    found.push('journals agree that are not there');
  }
  if ((seen.title.match(/145 is admitted|Nobody|takes the lane|Should A|is refused|Only E|its answer|tickets admitted|battery/g) ?? []).length > 1) {
    found.push('two titles at once');
  }
  return found;
}
