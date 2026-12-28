/**
 * Checks JSON from the server and gives it a type in one step, so that the types used in this
 * application cannot differ from what is really checked. Unknown extra fields are ignored.
 */
export type Decoder<T> = (value: unknown, path: string) => T;
export type Decoded<D> = D extends Decoder<infer T> ? T : never;

export class DecodeError extends Error {
  override name = 'DecodeError';
}

function wrong(path: string, expected: string): never {
  throw new DecodeError(`${path} is not ${expected}`);
}

export const string: Decoder<string> = (value, path) =>
  typeof value === 'string' ? value : wrong(path, 'a string');

export const integer: Decoder<number> = (value, path) =>
  Number.isSafeInteger(value) ? (value as number) : wrong(path, 'an integer');

export const boolean: Decoder<boolean> = (value, path) =>
  typeof value === 'boolean' ? value : wrong(path, 'a boolean');

export const oneOf =
  <const T extends string>(...options: T[]): Decoder<T> =>
  (value, path) =>
    options.find((option) => option === value) ?? wrong(path, options.join(' or '));

export const nullable =
  <T>(decoder: Decoder<T>): Decoder<T | null> =>
  (value, path) =>
    value === null ? null : decoder(value, path);

export const list =
  <T>(decoder: Decoder<T>): Decoder<readonly T[]> =>
  (value, path) =>
    Array.isArray(value)
      ? value.map((element, index) => decoder(element, `${path}[${index}]`))
      : wrong(path, 'a list');

export const object =
  <F extends Record<string, Decoder<unknown>>>(
    fields: F,
  ): Decoder<{ readonly [K in keyof F]: Decoded<F[K]> }> =>
  (value, path) => {
    if (typeof value !== 'object' || value === null || Array.isArray(value)) {
      return wrong(path, 'an object');
    }
    const source = value as Record<string, unknown>;
    return Object.fromEntries(
      Object.entries(fields).map(([name, decoder]) => [
        name,
        decoder(source[name], `${path}.${name}`),
      ]),
    ) as { readonly [K in keyof F]: Decoded<F[K]> };
  };
