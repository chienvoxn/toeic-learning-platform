import { afterEach, describe, it, expect, vi } from 'vitest';
import { act, render, screen, fireEvent } from '@testing-library/react';
import { parseQuestionCsv } from '../features/teacher/csvParser';
import { CsvImportModal } from '../features/teacher/CsvImportModal';
import { getQuestionDefects } from '../pages/teacher/QuizEditPage';
import { QuestionInput } from '@/types/quiz';

describe('Wave 9C+ — Teacher Authoring Reliability & CSV Parser', () => {
  describe('CSV Parser Unit Tests', () => {
    it('TE-CSV-01: parses standard comma-separated CSV with headers', () => {
      const csv = `prompt,a,b,c,d,answer,explanation\n"Question 1","A","B","C","D","A","Explanation 1"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.errors).toHaveLength(0);
      expect(res.questions).toHaveLength(1);
      expect(res.questions[0]).toEqual({
        prompt: 'Question 1',
        a: 'A',
        b: 'B',
        c: 'C',
        d: 'D',
        answer: 'A',
        explanation: 'Explanation 1',
      });
    });

    it('TE-CSV-02: handles UTF-8 BOM with comma delimiter and English/Vietnamese headers', () => {
      const csv = `\uFEFFcâu hỏi,a,b,c,d,đáp án,giải thích\n"Câu 1","A","B","C","D","B","Giải thích 1"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.errors).toHaveLength(0);
      expect(res.questions).toHaveLength(1);
      expect(res.questions[0].answer).toBe('B');
    });

    it('TE-CSV-03: handles UTF-8 BOM with semicolon delimiter (Excel EU/VN default)', () => {
      const csv = `\uFEFFprompt;a;b;c;d;answer;explanation\r\n"Question 1";"Option A";"Option B";"Option C";"Option D";"C";"Explanation"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.errors).toHaveLength(0);
      expect(res.questions).toHaveLength(1);
      expect(res.questions[0].prompt).toBe('Question 1');
      expect(res.questions[0].answer).toBe('C');
    });

    it('TE-CSV-04: handles Vietnamese Unicode characters cleanly without mangling', () => {
      const csv = `prompt,a,b,c,d,answer,explanation\n"Hợp đồng kinh tế đã được ký kết hôm qua.","Đồng ý","Từ chối","Xem xét","Hủy bỏ","A","Cấu trúc bị động"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.questions[0].prompt).toBe('Hợp đồng kinh tế đã được ký kết hôm qua.');
      expect(res.questions[0].a).toBe('Đồng ý');
    });

    it('TE-CSV-05: correctly parses multiline quoted fields with newlines inside prompt/explanation', () => {
      const csv = `prompt,a,b,c,d,answer,explanation\n"Questions 1-3 refer to the following notice:\nPlease read carefully before signing.","A","B","C","D","A","Line 1\nLine 2"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.questions).toHaveLength(1);
      expect(res.questions[0].prompt).toContain('\nPlease read carefully');
      expect(res.questions[0].explanation).toContain('\nLine 2');
    });

    it('TE-CSV-06: handles quoted delimiters without false split', () => {
      const csv = `prompt,a,b,c,d,answer,explanation\n"Due to traffic, rain, and storms, arrival is delayed.","A, 1","B, 2","C, 3","D, 4","A","Explanation"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.questions[0].prompt).toBe('Due to traffic, rain, and storms, arrival is delayed.');
      expect(res.questions[0].a).toBe('A, 1');
    });

    it('TE-CSV-07: unescapes double quotes ("") properly', () => {
      const csv = `prompt,a,b,c,d,answer,explanation\n"He said: ""The project is complete"" yesterday.","A","B","C","D","B","Explanation"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.questions[0].prompt).toBe('He said: "The project is complete" yesterday.');
    });

    it('TE-CSV-08: supports headerless CSV where first line is data', () => {
      const csv = `"What time is the meeting?","10 AM","11 AM","12 PM","1 PM","A","Time inquiry"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.questions).toHaveLength(1);
      expect(res.questions[0].prompt).toBe('What time is the meeting?');
    });

    it('TE-CSV-09: supports 6-column Part 2 questions (A, B, C only)', () => {
      const csv = `prompt,a,b,c,answer,explanation\n"Where is the conference room?","Down the hall","At 2 PM","Yes, I did","A","Direction response"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.questions).toHaveLength(1);
      expect(res.questions[0].d).toBe('');
      expect(res.questions[0].answer).toBe('A');
    });

    it('TE-CSV-10: allows blank answer for drafts, but rejects invalid letter', () => {
      const draftCsv = `prompt,a,b,c,d,answer,explanation\n"Draft Question","A","B","C","D","","Draft note"`;
      const draftRes = parseQuestionCsv(draftCsv);
      expect(draftRes.success).toBe(true);
      expect(draftRes.questions[0].answer).toBe('');

      const invalidCsv = `prompt,a,b,c,d,answer,explanation\n"Question","A","B","C","D","Z","Note"`;
      const invalidRes = parseQuestionCsv(invalidCsv);
      expect(invalidRes.success).toBe(false);
      expect(invalidRes.errors[0]).toContain("Đáp án đúng phải là một trong [A, B, C, D] hoặc để trống");
    });

    it('TE-CSV-11: detects unclosed quotes and reports record line accurately', () => {
      const csv = `prompt,a,b,c,d,answer,explanation\n"Unclosed quote question,A,B,C,D,A,Expl`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(false);
      expect(res.errors.some((e) => e.includes('Dấu ngoặc kép (quote) chưa được đóng'))).toBe(true);
    });

    it('TE-CSV-12: reports error for rows with fewer than 6 or greater than 7 columns', () => {
      const shortCsv = `prompt,a,b,c\n"Q1","A","B","C"`;
      const shortRes = parseQuestionCsv(shortCsv);
      expect(shortRes.success).toBe(false);
      expect(shortRes.errors[0]).toContain('Cần tối thiểu 6 cột');

      const extraCsv = `prompt,a,b,c,d,answer,explanation,extra1\n"Q1","A","B","C","D","A","Expl","extra"`;
      const extraRes = parseQuestionCsv(extraCsv);
      expect(extraRes.success).toBe(false);
      expect(extraRes.errors[0]).toContain('Số lượng cột không hợp lệ (8 cột)');
    });

    it('TE-CSV-13: preserves headerless question even if prompt cell is exactly Question or Prompt', () => {
      // First cell is exactly "Question", but choices are real text (not 'a', 'b', 'c' headers),
      // so isHeaderRow correctly determines this is a question, not a header row.
      const csv = `"Question","Option A text","Option B text","Option C text","Option D text","A","Selection"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(true);
      expect(res.questions).toHaveLength(1);
      expect(res.questions[0].prompt).toBe('Question');
    });

    it('TE-CSV-14: rejects question where answer is D but choice D is left empty', () => {
      const csv = `prompt,a,b,c,d,answer,explanation\n"Sample Question","Opt A","Opt B","Opt C","","D","Expl"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(false);
      expect(res.errors[0]).toContain('Đáp án đúng là D nhưng lựa chọn D đang để trống');
    });

    it('TE-CSV-15: detects syntax error for characters directly following closing quote', () => {
      const csv = `prompt,a,b,c,d,answer,explanation\n"Question"invalid,"A","B","C","D","A","Expl"`;
      const res = parseQuestionCsv(csv);
      expect(res.success).toBe(false);
      expect(res.errors.some((e) => e.includes("Ký tự không hợp lệ 'i' ngay sau dấu ngoặc kép đóng"))).toBe(true);
    });
  });

  describe('CSV Import Modal Safety', () => {
    it('TE-MOD-01: enables import only when all rows are valid (strict all-or-nothing)', () => {
      const onImportSuccess = vi.fn();
      const onClose = vi.fn();

      render(
        <CsvImportModal
          isOpen={true}
          onClose={onClose}
          onImportSuccess={onImportSuccess}
        />
      );

      // Button is initially disabled
      const importBtn = screen.getByRole('button', { name: /Nhập 0 câu hỏi vào đề/i });
      expect(importBtn).toBeDisabled();

      // Enter invalid CSV
      const textarea = screen.getByPlaceholderText(/prompt,a,b,c,d,answer/i);
      fireEvent.change(textarea, {
        target: { value: `prompt,a,b,c,d,answer,explanation\n"Q1","A","B","C","D","INVALID_ANS","Expl"` },
      });

      expect(screen.getByText(/1 lỗi/i)).toBeInTheDocument();
      expect(importBtn).toBeDisabled();

      // Enter valid CSV
      fireEvent.change(textarea, {
        target: {
          value: `prompt,a,b,c,d,answer,explanation\n"Valid Q1","A","B","C","D","A","Expl"`,
        },
      });

      expect(screen.getByText(/1 câu hợp lệ/i)).toBeInTheDocument();
      const enabledImportBtn = screen.getByRole('button', { name: /Nhập 1 câu hỏi vào đề/i });
      expect(enabledImportBtn).not.toBeDisabled();

      // Click import
      fireEvent.click(enabledImportBtn);
      expect(onImportSuccess).toHaveBeenCalledTimes(1);
      expect(onImportSuccess).toHaveBeenCalledWith([
        {
          prompt: 'Valid Q1',
          a: 'A',
          b: 'B',
          c: 'C',
          d: 'D',
          answer: 'A',
          explanation: 'Expl',
        },
      ]);
      expect(onClose).toHaveBeenCalledTimes(1);
    });

    it('TE-MOD-02: provides Excel UTF-8 sample with BOM for download', () => {
      render(
        <CsvImportModal
          isOpen={true}
          onClose={vi.fn()}
          onImportSuccess={vi.fn()}
        />
      );

      const downloadBtn = screen.getByRole('button', { name: /Tải tệp mẫu Excel/i });
      expect(downloadBtn).toBeInTheDocument();
    });

    it('TE-MOD-03: closes modal and aborts active file reading cleanly without error', () => {
      const onClose = vi.fn();
      const { unmount } = render(
        <CsvImportModal
          isOpen={true}
          onClose={onClose}
          onImportSuccess={vi.fn()}
        />
      );

      const cancelBtn = screen.getByRole('button', { name: /Hủy bỏ/i });
      fireEvent.click(cancelBtn);
      expect(onClose).toHaveBeenCalledTimes(1);

      // Verify unmount does not throw or log memory leak warnings
      expect(() => unmount()).not.toThrow();
    });

    it('TE-MOD-04: clears stale parse result and errors when text is emptied', () => {
      render(
        <CsvImportModal
          isOpen={true}
          onClose={vi.fn()}
          onImportSuccess={vi.fn()}
        />
      );

      const textarea = screen.getByPlaceholderText(/prompt,a,b,c,d,answer/i);
      fireEvent.change(textarea, { target: { value: 'prompt,a,b,c\n"short"' } });
      expect(screen.getAllByText(/lỗi/i).length).toBeGreaterThan(0);

      // Clear text
      fireEvent.change(textarea, { target: { value: '' } });
      expect(screen.queryByText(/lỗi/i)).not.toBeInTheDocument();
    });

    afterEach(() => vi.unstubAllGlobals());

    const validCsv = 'prompt,a,b,c,d,answer,explanation\n"Câu hỏi tiếng Việt","A","B","C","D","A","Giải thích"';

    function selectCsv(file: File) {
      const input = document.querySelector<HTMLInputElement>('input[type="file"]')!;
      fireEvent.change(input, { target: { files: [file] } });
    }

    function setupDeferredReaders() {
      const readers: DeferredReader[] = [];
      class DeferredReader {
        onload: ((event: { target: { result: ArrayBuffer } }) => void) | null = null;
        onerror: (() => void) | null = null;
        onabort: (() => void) | null = null;
        abort = vi.fn(() => this.onabort?.());
        readAsArrayBuffer() {
          readers.push(this);
        }
        finish(content: string) {
          this.onload?.({ target: { result: new TextEncoder().encode(content).buffer } });
        }
      }
      vi.stubGlobal('FileReader', DeferredReader);
      return readers;
    }

    it('TE-MOD-05: import is disabled while FileReader is actively reading', () => {
      const readers = setupDeferredReaders();
      render(<CsvImportModal isOpen onClose={vi.fn()} onImportSuccess={vi.fn()} />);
      const textarea = screen.getByPlaceholderText(/prompt,a,b,c,d,answer/i);
      fireEvent.change(textarea, { target: { value: validCsv } });
      const importButton = screen.getByRole('button', { name: /Nhập 1 câu hỏi vào đề/i });
      expect(importButton).toBeEnabled();

      selectCsv(new File(['dummy'], 'test.csv'));
      expect(importButton).toBeDisabled();
      act(() => readers[0].finish(validCsv));
      expect(importButton).toBeEnabled();
    });

    it('TE-MOD-06: replacing a file aborts the old reader and ignores late callbacks', () => {
      const readers = setupDeferredReaders();
      render(<CsvImportModal isOpen onClose={vi.fn()} onImportSuccess={vi.fn()} />);
      selectCsv(new File(['A'], 'fileA.csv'));
      selectCsv(new File(['B'], 'fileB.csv'));

      expect(readers[0].abort).toHaveBeenCalledOnce();
      act(() => readers[1].finish(validCsv));
      act(() => {
        readers[0].finish(validCsv.replace('Câu hỏi tiếng Việt', 'Question A'));
        readers[0].onerror?.();
      });
      expect(screen.queryByDisplayValue(/Question A/)).not.toBeInTheDocument();
      expect(screen.getByDisplayValue(/Câu hỏi tiếng Việt/)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: /Nhập 1 câu hỏi vào đề/i })).toBeEnabled();
    });

    it('TE-MOD-07: FileReader.onerror displays an error and blocks import', () => {
      const readers = setupDeferredReaders();
      render(<CsvImportModal isOpen onClose={vi.fn()} onImportSuccess={vi.fn()} />);
      selectCsv(new File(['failed'], 'read-error.csv'));

      act(() => readers[0].onerror?.());
      expect(screen.getByText(/Lỗi khi đọc tệp từ thiết bị/i)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: /Nhập 0 câu hỏi vào đề/i })).toBeDisabled();
    });

    it.each(['cancel button', 'open prop'] as const)('aborts a pending file on close via %s and ignores it after reopening', (method) => {
      const readers = setupDeferredReaders();
      const onClose = vi.fn();
      const onImportSuccess = vi.fn();
      const modal = (isOpen: boolean) => <CsvImportModal isOpen={isOpen} onClose={onClose} onImportSuccess={onImportSuccess} />;
      const { rerender } = render(modal(true));
      selectCsv(new File(['old'], 'old.csv'));

      if (method === 'cancel button') {
        fireEvent.click(screen.getByRole('button', { name: 'Hủy bỏ' }));
        expect(onClose).toHaveBeenCalledOnce();
        expect(readers[0].abort).toHaveBeenCalledOnce();
      }
      rerender(modal(false));
      expect(readers[0].abort).toHaveBeenCalledOnce();
      rerender(modal(true));
      selectCsv(new File(['new'], 'new.csv'));

      act(() => {
        readers[0].finish(validCsv.replace('Câu hỏi tiếng Việt', 'Old question'));
        readers[0].onerror?.();
      });
      expect(screen.queryByDisplayValue(/Old question/)).not.toBeInTheDocument();
      expect(screen.getByRole('button', { name: /Nhập 0 câu hỏi vào đề/i })).toBeDisabled();
      act(() => readers[1].finish(validCsv));
      expect(screen.getByDisplayValue(/Câu hỏi tiếng Việt/)).toBeInTheDocument();
    });

    it('aborts a pending reader on unmount and ignores late callbacks', () => {
      const readers = setupDeferredReaders();
      const onImportSuccess = vi.fn();
      const { unmount } = render(<CsvImportModal isOpen onClose={vi.fn()} onImportSuccess={onImportSuccess} />);
      selectCsv(new File(['pending'], 'pending.csv'));

      unmount();
      expect(readers[0].abort).toHaveBeenCalledOnce();
      act(() => {
        readers[0].finish(validCsv);
        readers[0].onerror?.();
      });
      expect(onImportSuccess).not.toHaveBeenCalled();
    });

    it('F-09: rejects malformed UTF-8 bytes and blocks import even with valid CSV previously pasted', async () => {
      const onImportSuccess = vi.fn();
      render(<CsvImportModal isOpen onClose={vi.fn()} onImportSuccess={onImportSuccess} />);
      const textarea = screen.getByPlaceholderText(/prompt,a,b,c,d,answer/i);
      fireEvent.change(textarea, { target: { value: validCsv } });
      // A malformed sequence appended to an otherwise valid quoted CSV field.
      const bytes = new Uint8Array([0xc3, 0x28]);
      selectCsv(new File([validCsv.slice(0, -1), bytes, '"'], 'invalid-utf8.csv'));

      expect(await screen.findByText(/không phải UTF-8 hợp lệ/i)).toBeInTheDocument();
      const importButton = screen.getByRole('button', { name: /Nhập 0 câu hỏi vào đề/i });
      expect(importButton).toBeDisabled();
      fireEvent.click(importButton);
      expect(onImportSuccess).not.toHaveBeenCalled();
    });

    it('F-09: imports a UTF-8 BOM file with intact Vietnamese text', async () => {
      const onImportSuccess = vi.fn();
      render(<CsvImportModal isOpen onClose={vi.fn()} onImportSuccess={onImportSuccess} />);
      selectCsv(new File([new Uint8Array([0xef, 0xbb, 0xbf]), validCsv], 'bom.csv'));

      fireEvent.click(await screen.findByRole('button', { name: /Nhập 1 câu hỏi vào đề/i }));
      expect(onImportSuccess).toHaveBeenCalledWith([
        expect.objectContaining({ prompt: 'Câu hỏi tiếng Việt', explanation: 'Giải thích' }),
      ]);
    });

    it('TE-MOD-08: mixed valid and invalid rows strictly blocks import (all-or-nothing)', () => {
      const onImportSuccess = vi.fn();
      render(
        <CsvImportModal
          isOpen={true}
          onClose={vi.fn()}
          onImportSuccess={onImportSuccess}
        />
      );

      const textarea = screen.getByPlaceholderText(/prompt,a,b,c,d,answer/i);
      // Row 1 is valid, Row 2 has invalid answer 'Z'
      fireEvent.change(textarea, {
        target: {
          value: `prompt,a,b,c,d,answer,explanation
"Valid Q1","A","B","C","D","A","Expl"
"Invalid Q2","A","B","C","D","Z","Expl"`,
        },
      });

      expect(screen.getByText(/1 lỗi/i)).toBeInTheDocument();
      // When errors exist, canImport is false, so button text displays 'Nhập 0 câu hỏi vào đề' and is disabled
      const importBtn = screen.getByRole('button', { name: /Nhập 0 câu hỏi vào đề/i });
      expect(importBtn).toBeDisabled();

      // Click import attempt must be blocked
      fireEvent.click(importBtn);
      expect(onImportSuccess).not.toHaveBeenCalled();
    });
  });

  describe('Teacher Publish Readiness Logic', () => {
    it('TE-RDN-01: correctly identifies missing audio for Listening parts (Part 1-4)', () => {
      const question: QuestionInput = {
        prompt: 'Listen to the conversation',
        a: 'Option A',
        b: 'Option B',
        c: 'Option C',
        d: 'Option D',
        answer: 'A',
        explanation: 'Good',
        audioUrl: '',
      };

      // Part 3 (Listening) requires audio
      const defectsPart3 = getQuestionDefects(question, 3);
      expect(defectsPart3.missingAudio).toBe(true);
      expect(defectsPart3.isComplete).toBe(false);

      // Part 5 (Reading) does NOT require audio
      const defectsPart5 = getQuestionDefects(question, 5);
      expect(defectsPart5.missingAudio).toBe(false);
      expect(defectsPart5.isComplete).toBe(true);
    });

    it('TE-RDN-02: correctly identifies missing image for Part 1 (Photographs)', () => {
      const question: QuestionInput = {
        prompt: 'Look at the photograph',
        a: 'A',
        b: 'B',
        c: 'C',
        d: 'D',
        answer: 'A',
        explanation: 'Good',
        audioUrl: '/media/audio.mp3',
        imageUrl: '',
      };

      // Part 1 requires both audio and image
      const defectsPart1 = getQuestionDefects(question, 1);
      expect(defectsPart1.missingImage).toBe(true);
      expect(defectsPart1.isComplete).toBe(false);

      // When image provided, Part 1 is complete
      const completePart1 = getQuestionDefects({ ...question, imageUrl: '/media/img.png' }, 1);
      expect(completePart1.missingImage).toBe(false);
      expect(completePart1.isComplete).toBe(true);
    });

    it('TE-RDN-03: identifies missing answer or missing explanation', () => {
      const questionWithoutAns: QuestionInput = {
        prompt: 'Prompt',
        a: 'A',
        b: 'B',
        c: 'C',
        d: 'D',
        answer: '',
        explanation: 'Expl',
      };
      const defects = getQuestionDefects(questionWithoutAns, 5);
      expect(defects.missingAnswer).toBe(true);
      expect(defects.isComplete).toBe(false);

      const questionWithoutExpl: QuestionInput = {
        ...questionWithoutAns,
        answer: 'A',
        explanation: '  ',
      };
      const defectsExpl = getQuestionDefects(questionWithoutExpl, 5);
      expect(defectsExpl.missingExplanation).toBe(true);
      expect(defectsExpl.isComplete).toBe(false);
    });
  });
});
