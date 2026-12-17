import { afterEach, expect, it, vi } from 'vitest';
import { importVocabularyCsv } from '@/api/vocabulary';
import { formatVocabularyCsvError, previewVocabularyCsv } from '@/features/teacher/vocabulary/vocabularyCsv';
import { ApiError } from '@/types/api';

const header = 'english_word,ipa,part_of_speech,vietnamese_meaning,example_sentence_en,example_sentence_vi';

afterEach(() => vi.unstubAllGlobals());

it('previews quoted UTF-8 data and identifies an empty record by line', () => {
  const csv = `\uFEFF${header}\r\ninvoice,/ɪn/,noun,hóa đơn,"Pay, please.",Vui lòng thanh toán.\r\n`;
  expect(previewVocabularyCsv(csv)).toEqual({ count: 1, errors: [] });
  const invalid = previewVocabularyCsv(csv + ',,,,,');
  expect(invalid.count).toBe(2);
  expect(invalid.errors).toContain('Dòng 3 · english_word là trường bắt buộc.');
});

it('uploads the original file with APPEND and the deck version', async () => {
  const file = new File([header], 'words.csv', { type: 'text/csv' });
  const fetch = vi.fn((_url: string, init: RequestInit) => {
    expect((init.headers as Headers).get('If-Match')).toBe('7');
    expect((init.headers as Headers).has('Content-Type')).toBe(false);
    expect((init.body as FormData).get('mode')).toBe('APPEND');
    expect((init.body as FormData).get('file')).toBe(file);
    return Promise.resolve(Response.json({ created: 1, skipped: 0 }));
  });
  vi.stubGlobal('fetch', fetch);
  await expect(importVocabularyCsv('deck', 7, file)).resolves.toEqual({ created: 1, skipped: 0 });
  expect(fetch).toHaveBeenCalledWith('/ms/v1/vocabulary/decks/deck/import', expect.objectContaining({ method: 'POST' }));
});

it('displays backend row errors and identifies stale versions', () => {
  expect(formatVocabularyCsvError(new ApiError(400, 'Invalid CSV', {
    code: 'CSV_INVALID', details: [{ line: 3, field: 'ipa', code: 'REQUIRED' }],
  })).rows).toEqual(['Dòng 3 · ipa (REQUIRED)']);
  expect(formatVocabularyCsvError(new ApiError(409, 'Conflict', { code: 'STALE_VERSION' })).isStaleVersion).toBe(true);
});
