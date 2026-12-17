import { afterEach, expect, it, vi } from 'vitest';
import { getVocabularyDeckDetail } from '@/api/vocabulary';

afterEach(() => vi.unstubAllGlobals());

it('refetches cards even when the deck ETag is unchanged', async () => {
  const initial = { deck: { version: 0 }, cards: [] };
  let server = initial as { deck: { version: number }; cards: string[] };
  // A browser revalidating the unchanged ETag receives 304 and reuses its body.
  vi.stubGlobal('fetch', vi.fn((_url, options: RequestInit) =>
    Promise.resolve(Response.json(options.cache === 'no-store' ? server : initial)),
  ));
  await expect(getVocabularyDeckDetail('deck', true)).resolves.toEqual(initial);
  for (const cards of [['a', 'b'], ['edited', 'b'], ['b', 'edited'], ['b']]) {
    server = { ...initial, cards };
    await expect(getVocabularyDeckDetail('deck', true)).resolves.toEqual(server);
  }
});
