import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { importVocabularyCsv } from '@/api/vocabulary';
import { Button } from '@/components/atoms/Button';
import {
  Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle,
} from '@/components/atoms/Dialog';
import { Input } from '@/components/atoms/Input';
import { formatVocabularyCsvError, MAX_CSV_BYTES, previewVocabularyCsv } from './vocabularyCsv';

interface Props {
  deckId: string;
  version: number;
  onClose: () => void;
  onImported: (created: number) => Promise<void>;
  onStale: () => Promise<void>;
  onUnauthorized: () => void;
}

export function VocabularyCsvImportDialog({ deckId, version, onClose, onImported, onStale, onUnauthorized }: Props) {
  const [file, setFile] = useState<File>();
  const [preview, setPreview] = useState<ReturnType<typeof previewVocabularyCsv>>();
  const [reading, setReading] = useState(false);
  const [error, setError] = useState<ReturnType<typeof formatVocabularyCsvError>>();
  const [refreshing, setRefreshing] = useState(false);
  const mutation = useMutation({
    mutationFn: (csv: File) => importVocabularyCsv(deckId, version, csv),
    onSuccess: (result) => onImported(result.created),
    onError: (cause) => {
      const formatted = formatVocabularyCsvError(cause);
      if (formatted.isUnauthorized) onUnauthorized();
      setError(formatted);
    },
  });

  async function selectFile(selected?: File) {
    setFile(selected);
    setPreview(undefined);
    setError(undefined);
    if (!selected) return;
    if (selected.size > MAX_CSV_BYTES) {
      setPreview({ count: 0, errors: ['Tệp CSV vượt quá 1 MiB.'] });
      return;
    }
    setReading(true);
    try {
      const text = new TextDecoder('utf-8', { fatal: true }).decode(await selected.arrayBuffer());
      setPreview(previewVocabularyCsv(text));
    } catch {
      setPreview({ count: 0, errors: ['Không thể đọc tệp CSV UTF-8.'] });
    } finally {
      setReading(false);
    }
  }

  async function reloadVersion() {
    setRefreshing(true);
    try {
      await onStale();
      setError(undefined);
    } catch {
      setError((current) => current && { ...current, message: 'Không thể tải phiên bản mới. Vui lòng thử lại.' });
    } finally {
      setRefreshing(false);
    }
  }

  const busy = reading || refreshing || mutation.isPending;
  const rowErrors = [...(preview?.errors ?? []), ...(error?.rows ?? [])];
  return (
    <Dialog open onOpenChange={(open) => { if (!open && !busy) onClose(); }}>
      <DialogContent className="w-[calc(100%-2rem)] max-h-[90vh] overflow-y-auto" hideCloseButton={busy}>
        <DialogHeader>
          <DialogTitle>Nhập CSV</DialogTitle>
          <DialogDescription>Thêm thẻ vào bộ hiện tại. Chọn tệp CSV UTF-8 tối đa 1 MiB và 1.000 dòng dữ liệu.</DialogDescription>
        </DialogHeader>
        <div className="space-y-2">
          <label htmlFor="vocabulary-csv" className="text-sm font-medium">Tệp CSV</label>
          <Input id="vocabulary-csv" type="file" accept=".csv,text/csv" disabled={busy || error?.isStaleVersion}
            onChange={(event) => void selectFile(event.currentTarget.files?.[0])} />
          {reading && <p role="status">Đang đọc tệp…</p>}
          {preview && <p role="status">{preview.count} dòng dữ liệu</p>}
          {error && <p role="alert" className="text-sm text-destructive">{error.message}</p>}
          {rowErrors.length > 0 && (
            <ul aria-label="Lỗi theo dòng" className="max-h-40 overflow-y-auto list-disc pl-5 text-sm text-destructive">
              {rowErrors.map((message, index) => <li key={index}>{message}</li>)}
            </ul>
          )}
        </div>
        <DialogFooter>
          <Button variant="outline" disabled={busy} onClick={onClose}>Hủy</Button>
          {error?.isStaleVersion ? (
            <Button disabled={busy} onClick={() => void reloadVersion()}>Tải phiên bản mới</Button>
          ) : (
            <Button disabled={busy || !file || !preview?.count || rowErrors.length > 0}
              onClick={() => { if (file) mutation.mutate(file); }}>
              {mutation.isPending ? 'Đang nhập…' : 'Nhập thẻ'}
            </Button>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
