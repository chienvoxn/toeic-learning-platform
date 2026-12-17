import { QuestionInput } from '@/types/quiz';

export interface CsvParseResult {
  success: boolean;
  questions: QuestionInput[];
  errors: string[];
}

/**
 * Auto-detect delimiter (, or ;) outside quoted regions in the first non-empty line.
 */
function detectDelimiter(content: string): string {
  let inQuotes = false;
  let commas = 0;
  let semicolons = 0;

  for (let i = 0; i < content.length; i++) {
    const char = content[i];
    if (char === '"') {
      if (inQuotes && content[i + 1] === '"') {
        i++; // skip escaped quote
      } else {
        inQuotes = !inQuotes;
      }
    } else if (!inQuotes) {
      if (char === ',') commas++;
      else if (char === ';') semicolons++;
      else if (char === '\n' || char === '\r') {
        if (commas > 0 || semicolons > 0) break;
      }
    }
  }

  return semicolons > commas ? ';' : ',';
}

interface ParsedRecord {
  lineNum: number;
  cols: string[];
}

/**
 * Tokenize CSV into rows and columns using a character-by-character state machine.
 * Correctly handles:
 * - Leading UTF-8 BOM
 * - Comma and Semicolon delimiters
 * - Quoted fields containing delimiters, newlines (multiline), and escaped quotes ("")
 * - CRLF and LF line endings
 * - Accurate 1-based start line numbers for records
 */
export function tokenizeCsv(content: string, delimiter: string, errors: string[], keepBlankFields = false): ParsedRecord[] {
  const records: ParsedRecord[] = [];
  let currentRow: string[] = [];
  let currentCell = '';
  let inQuotes = false;
  let quoteClosed = false;
  let currentLine = 1;
  let recordStartLine = 1;

  for (let i = 0; i < content.length; i++) {
    const char = content[i];

    if (char === '"') {
      if (inQuotes) {
        if (content[i + 1] === '"') {
          currentCell += '"';
          i++; // consume escaped quote
        } else {
          inQuotes = false;
          quoteClosed = true;
        }
      } else {
        if (currentCell.trim().length > 0) {
          errors.push(`Dòng ${currentLine}: Ký tự ngoặc kép không hợp lệ bên trong trường chưa được bao bọc ngoặc kép.`);
        }
        inQuotes = true;
        quoteClosed = false;
      }
    } else if (char === delimiter && !inQuotes) {
      currentRow.push(currentCell.trim());
      currentCell = '';
      quoteClosed = false;
    } else if ((char === '\r' || char === '\n') && !inQuotes) {
      if (char === '\r' && content[i + 1] === '\n') {
        i++; // handle CRLF
      }
      currentRow.push(currentCell.trim());
      const hasContent = keepBlankFields
        ? currentRow.length > 1 || currentCell.length > 0
        : currentRow.some((c) => c.length > 0);
      currentCell = '';
      quoteClosed = false;

      // Only push non-empty rows
      if (hasContent) {
        records.push({ lineNum: recordStartLine, cols: currentRow });
      }

      currentRow = [];
      currentLine++;
      recordStartLine = currentLine;
    } else {
      if (char === '\n') {
        currentLine++;
      }
      if (quoteClosed && char.trim().length > 0) {
        errors.push(`Dòng ${currentLine}: Ký tự không hợp lệ '${char}' ngay sau dấu ngoặc kép đóng.`);
        quoteClosed = false;
      }
      currentCell += char;
    }
  }

  if (inQuotes) {
    errors.push(`Dòng ${recordStartLine}: Dấu ngoặc kép (quote) chưa được đóng.`);
  }

  // Push final cell/row if remaining
  currentRow.push(currentCell.trim());
  const hasContent = keepBlankFields
    ? currentRow.length > 1 || currentCell.length > 0
    : currentRow.some((c) => c.length > 0);
  if (hasContent) {
    records.push({ lineNum: recordStartLine, cols: currentRow });
  }

  return records;
}

/**
 * Checks whether the first record represents a header row.
 * Requires prompt header together with choices/answer, or choice + answer headers,
 * preventing a real question that begins with "Question" or "Prompt" from being lost as a header.
 */
function isHeaderRow(cols: string[]): boolean {
  if (cols.length === 0) return false;
  const normalized = cols.map((c) => c.toLowerCase().trim());
  const firstCol = normalized[0];

  const isExplicitPromptHeader = ['prompt', 'câu hỏi', 'question', 'noi dung', 'nội dung'].includes(firstCol);
  const hasChoiceHeaders =
    (normalized[1] === 'a' || normalized[1] === 'lựa chọn a') &&
    (normalized[2] === 'b' || normalized[2] === 'lựa chọn b');
  const hasAnswerHeader = normalized.some((c) =>
    ['answer', 'đáp án', 'dap an', 'correct answer', 'key'].includes(c)
  );

  return (isExplicitPromptHeader && (hasChoiceHeaders || hasAnswerHeader)) || (hasChoiceHeaders && hasAnswerHeader);
}

/**
 * Parses CSV text for TOEIC Question import.
 * Expected columns:
 * - 6 columns (Part 2): prompt, a, b, c, answer, explanation
 * - 7 columns (Standard): prompt, a, b, c, d, answer, explanation
 *
 * Supports header auto-detection, auto delimiter detection, UTF-8 BOM, multiline quoted fields,
 * escaped quotes, draft answers (blank allowed), and strict structural validation.
 */
export function parseQuestionCsv(csvContent: string): CsvParseResult {
  const errors: string[] = [];
  const questions: QuestionInput[] = [];

  if (!csvContent || csvContent.trim().length === 0) {
    return { success: false, questions: [], errors: ['Tệp CSV không có nội dung.'] };
  }

  // 1. Strip leading UTF-8 BOM if present
  const cleanedContent = csvContent.replace(/^\uFEFF/, '');
  if (cleanedContent.trim().length === 0) {
    return { success: false, questions: [], errors: ['Tệp CSV trống.'] };
  }

  // 2. Detect delimiter (, or ;)
  const delimiter = detectDelimiter(cleanedContent);

  // 3. Tokenize via State Machine
  const records = tokenizeCsv(cleanedContent, delimiter, errors);

  if (records.length === 0) {
    if (errors.length === 0) {
      errors.push('Tệp CSV trống hoặc không có dòng dữ liệu hợp lệ.');
    }
    return { success: false, questions: [], errors };
  }

  // 4. Header detection
  let startIndex = 0;
  if (isHeaderRow(records[0].cols)) {
    startIndex = 1;
  }

  if (startIndex >= records.length) {
    return { success: false, questions: [], errors: ['Tệp CSV chỉ chứa dòng tiêu đề (header) mà không có dữ liệu câu hỏi.'] };
  }

  // 5. Row-by-row validation & model mapping
  for (let i = startIndex; i < records.length; i++) {
    const { lineNum, cols } = records[i];

    if (cols.length < 6) {
      errors.push(
        `Dòng ${lineNum}: Cần tối thiểu 6 cột (prompt, a, b, c, [d], answer, explanation). Hiện có ${cols.length} cột.`
      );
      continue;
    }

    if (cols.length > 7) {
      errors.push(
        `Dòng ${lineNum}: Số lượng cột không hợp lệ (${cols.length} cột). Định dạng yêu cầu là 6 cột (Part 2: A-C) hoặc 7 cột (A-D).`
      );
      continue;
    }

    let prompt = '';
    let a = '';
    let b = '';
    let c = '';
    let d: string | null = null;
    let rawAnswer = '';
    let explanation = '';

    if (cols.length === 6) {
      // 3 choices (Part 2): prompt, a, b, c, answer, explanation
      [prompt, a, b, c, rawAnswer, explanation] = cols;
    } else {
      // 4 choices (7 cols): prompt, a, b, c, d, answer, explanation
      [prompt, a, b, c, d, rawAnswer, explanation] = cols;
      if (d && !d.trim()) d = null;
    }

    const answer = rawAnswer ? rawAnswer.trim().toUpperCase() : '';

    if (!prompt || !prompt.trim()) {
      errors.push(`Dòng ${lineNum}: Nội dung câu hỏi (prompt) không được để trống.`);
      continue;
    }
    if (!a || !a.trim() || !b || !b.trim() || !c || !c.trim()) {
      errors.push(`Dòng ${lineNum}: Các lựa chọn A, B, C không được để trống.`);
      continue;
    }

    if (answer === 'D' && (!d || !d.trim())) {
      errors.push(`Dòng ${lineNum}: Đáp án đúng là D nhưng lựa chọn D đang để trống.`);
      continue;
    }

    const validLetters = d !== null ? ['A', 'B', 'C', 'D'] : ['A', 'B', 'C'];
    if (answer && !validLetters.includes(answer)) {
      errors.push(
        `Dòng ${lineNum}: Đáp án đúng phải là một trong [${validLetters.join(', ')}] hoặc để trống (nếu là nháp). Nhận được: '${answer}'`
      );
      continue;
    }

    questions.push({
      prompt: prompt.trim(),
      a: a.trim(),
      b: b.trim(),
      c: c.trim(),
      d: d ? d.trim() : '',
      answer,
      explanation: explanation ? explanation.trim() : '',
    });
  }

  return {
    success: errors.length === 0 && questions.length > 0,
    questions,
    errors,
  };
}
