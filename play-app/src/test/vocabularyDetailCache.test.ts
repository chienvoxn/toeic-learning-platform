import { fetchDeckDetail } from '@/api/vocabularyApi';

jest.mock('@/api/tokenStorage', () => ({ getStoredToken: async () => null }));

it('refetches cards even when the deck ETag is unchanged', async () => {
  const initial = { deck: { version: 0 }, cards: [] };
  let server = initial as { deck: { version: number }; cards: string[] };
  const originalFetch = global.fetch;
  // Model fetch returning the stored body after HTTP revalidation returns 304.
  global.fetch = jest.fn(async (_url, options: RequestInit) => ({
    ok: true,
    status: 200,
    json: async () => options.cache === 'no-store' ? server : initial,
  })) as typeof fetch;
  try {
    await expect(fetchDeckDetail('deck')).resolves.toEqual(initial);
    for (const cards of [['a', 'b'], ['edited', 'b'], ['b', 'edited'], ['b']]) {
      server = { ...initial, cards };
      await expect(fetchDeckDetail('deck')).resolves.toEqual(server);
    }
  } finally {
    global.fetch = originalFetch;
  }
});
