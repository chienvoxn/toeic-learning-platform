import { tokenizeCsv } from '@/features/teacher/csvParser';
import { ApiError } from '@/types/api';
import { formatVocabularyError } from './vocabularyErrors';

export const MAX_CSV_BYTES = 1024 * 1024;
const MAX_ROWS = 1000;
const requiredColumns = {
  english_word: 120,
  ipa: 120,
  part_of_speech: 32,
  vietnamese_meaning: 300,
  example_sentence_en: 500,
  example_sentence_vi: 500,
};

export function previewVocabularyCsv(text: string) {
  const errors: string[] = [];
  const [header, ...rows] = tokenizeCsv(text.replace(/^\uFEFF/, ''), ',', errors, true);
  if (!header) return { count: 0, errors: ['Tệp CSV trống hoặc thiếu dòng tiêu đề.'] };
  if (rows.length > MAX_ROWS) return { count: rows.length, errors: ['Tệp CSV vượt quá 1.000 dòng dữ liệu.'] };
  if (rows.length === 0) errors.push('Tệp CSV chưa có dòng dữ liệu.');

  const columns = new Map(header.cols.map((name, index) => [name, index]));
  for (const [field, limit] of Object.entries({ ...requiredColumns, toeic_tip: 400 })) {
    const index = columns.get(field);
    const required = field !== 'toeic_tip';
    if (index === undefined) {
      if (required) errors.push(`Dòng ${header.lineNum} · Thiếu cột ${field}.`);
      continue;
    }
    for (const { lineNum, cols } of rows) {
      const value = (cols[index] ?? '').replace(/^'(?=[=+@-])/, '');
      if (required && !value) {
        errors.push(`Dòng ${lineNum} · ${field} là trường bắt buộc.`);
      } else if (/[\p{Cc}<>]/u.test(value)) {
        errors.push(`Dòng ${lineNum} · ${field} chứa ký tự không hợp lệ.`);
      } else if (Array.from(value).length > limit) {
        errors.push(`Dòng ${lineNum} · ${field} vượt quá ${limit} ký tự.`);
      }
    }
  }
  return { count: rows.length, errors };
}

export function formatVocabularyCsvError(error: unknown) {
  const formatted = formatVocabularyError(error);
  if (!(error instanceof ApiError)) return { ...formatted, rows: [] };
  if (error.status === 413 || error.code === 'PAYLOAD_TOO_LARGE' || error.code === 'CSV_TOO_LARGE') {
    return { ...formatted, message: 'Tệp CSV vượt giới hạn kích thước hoặc số dòng cho phép (1 MiB, 1.000 dòng).', rows: [] };
  }
  if (error.status === 429 || error.code === 'RATE_LIMITED') {
    return { ...formatted, message: 'Bạn thao tác quá nhanh. Vui lòng đợi một lát rồi thử lại.', rows: [] };
  }
  const details = (error.details as { details?: unknown } | undefined)?.details;
  const rows = Array.isArray(details) ? details.flatMap((row: unknown) => {
    if (!row || typeof row !== 'object' || !('line' in row) || typeof row.line !== 'number') return [];
    const field = 'field' in row && typeof row.field === 'string' ? row.field : 'CSV';
    const code = 'code' in row && typeof row.code === 'string' ? row.code : 'VALIDATION';
    return [`Dòng ${row.line} · ${field} (${code})`];
  }) : [];
  return { ...formatted, rows };
}
