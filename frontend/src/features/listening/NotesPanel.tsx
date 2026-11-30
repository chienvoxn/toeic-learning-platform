import React, { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Clock, Edit2, Plus, RefreshCw, StickyNote, Trash2 } from 'lucide-react';
import {
  createNote,
  deleteNote,
  extractListeningErrorPayload,
  listNotes,
  updateNote,
} from '@/api/listening';
import { Button } from '@/components/atoms/Button';
import { SkeletonLoader } from '@/components/atoms/SkeletonLoader';
import { Alert } from '@/components/molecules/Alert';
import { EmptyState } from '@/components/molecules/EmptyState';
import { ListeningNote } from '@/types/listening';
import { getListeningErrorMessage } from './errors';
import { formatListeningDate, formatTimeMs, formatTimeSeconds } from './format';

const MAX_NOTE_CHARS = 2000;

export interface NotesPanelProps {
  lessonId: string;
  currentTimeSec: number;
  getCurrentTime: () => number;
  onSeek: (seconds: number) => void;
}

export function NotesPanel({
  lessonId,
  currentTimeSec,
  getCurrentTime,
  onSeek,
}: NotesPanelProps) {
  const queryClient = useQueryClient();
  const [body, setBody] = useState('');
  const [attachTimestamp, setAttachTimestamp] = useState(true);
  const [formError, setFormError] = useState<string | null>(null);

  const [editingNoteId, setEditingNoteId] = useState<string | null>(null);
  const [editBody, setEditBody] = useState('');
  const [editPositionMs, setEditPositionMs] = useState<number | null>(null);
  const [editError, setEditError] = useState<string | null>(null);
  const [editStale, setEditStale] = useState(false);

  const notesQuery = useQuery({
    queryKey: ['listening', 'notes', lessonId],
    enabled: Boolean(lessonId),
    queryFn: () => listNotes(lessonId),
  });

  const createMutation = useMutation({
    mutationFn: (payload: { positionMs: number | null; body: string }) =>
      createNote(lessonId, payload),
    onSuccess: async () => {
      setBody('');
      setFormError(null);
      await queryClient.invalidateQueries({
        queryKey: ['listening', 'notes', lessonId],
      });
    },
    onError: (error) => {
      setFormError(getListeningErrorMessage(error));
    },
  });

  const updateMutation = useMutation({
    mutationFn: (params: {
      noteId: string;
      version: number;
      positionMs: number | null;
      body: string;
    }) =>
      updateNote(params.noteId, {
        version: params.version,
        positionMs: params.positionMs,
        body: params.body,
      }),
    onSuccess: async () => {
      setEditingNoteId(null);
      setEditError(null);
      setEditStale(false);
      await queryClient.invalidateQueries({
        queryKey: ['listening', 'notes', lessonId],
      });
    },
    onError: (error) => {
      const payload = extractListeningErrorPayload(error);
      setEditStale(payload?.code === 'STALE_VERSION' || payload?.status === 409);
      setEditError(getListeningErrorMessage(error));
    },
  });

  const deleteMutation = useMutation({
    mutationFn: (noteId: string) => deleteNote(noteId),
    onSuccess: async () => {
      await queryClient.invalidateQueries({
        queryKey: ['listening', 'notes', lessonId],
      });
    },
    onError: (error) => {
      setFormError(getListeningErrorMessage(error));
    },
  });

  const handleCreateSubmit = (event: React.FormEvent) => {
    event.preventDefault();
    setFormError(null);
    const trimmed = body.trim();
    if (!trimmed) {
      setFormError('Vui lòng nhập nội dung ghi chú.');
      return;
    }
    if (trimmed.length > MAX_NOTE_CHARS) {
      setFormError(`Ghi chú tối đa ${MAX_NOTE_CHARS} ký tự.`);
      return;
    }
    const positionMs = attachTimestamp
      ? Math.max(0, Math.round(getCurrentTime() * 1000))
      : null;

    createMutation.mutate({ positionMs, body: trimmed });
  };

  const startEditing = (note: ListeningNote) => {
    setEditingNoteId(note.noteId);
    setEditBody(note.body);
    setEditPositionMs(note.positionMs);
    setEditError(null);
    setEditStale(false);
  };

  const handleUpdateSubmit = (event: React.FormEvent, note: ListeningNote) => {
    event.preventDefault();
    setEditError(null);
    setEditStale(false);
    const trimmed = editBody.trim();
    if (!trimmed) {
      setEditError('Nội dung ghi chú không được để trống.');
      return;
    }
    if (trimmed.length > MAX_NOTE_CHARS) {
      setEditError(`Ghi chú tối đa ${MAX_NOTE_CHARS} ký tự.`);
      return;
    }
    updateMutation.mutate({
      noteId: note.noteId,
      version: note.version,
      positionMs: editPositionMs,
      body: trimmed,
    });
  };

  const notes = notesQuery.data ?? [];

  return (
    <div className="space-y-4">
      <form onSubmit={handleCreateSubmit} className="space-y-3 rounded-md border border-border bg-background/60 p-3.5">
        <div className="flex items-center justify-between gap-2">
          <label htmlFor="new-listening-note" className="text-sm font-bold text-foreground">
            Thêm ghi chú cá nhân
          </label>
          <span className="font-mono text-xs text-ink-muted">
            {body.length} / {MAX_NOTE_CHARS}
          </span>
        </div>

        <textarea
          id="new-listening-note"
          rows={3}
          maxLength={MAX_NOTE_CHARS}
          value={body}
          onChange={(e) => setBody(e.target.value)}
          disabled={createMutation.isPending}
          placeholder="Ghi lại từ vựng, cụm câu hay cần nhớ..."
          className="w-full rounded-md border-[1.5px] border-border bg-surface px-3 py-2 text-sm text-foreground placeholder:text-muted-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        />

        <div className="flex flex-wrap items-center justify-between gap-3">
          <label className="inline-flex items-center gap-2 text-xs font-bold text-foreground cursor-pointer">
            <input
              type="checkbox"
              checked={attachTimestamp}
              onChange={(e) => setAttachTimestamp(e.target.checked)}
              className="h-4 w-4 rounded-sm border-border"
            />
            <span>
              Gắn mốc hiện tại ({formatTimeSeconds(currentTimeSec)})
            </span>
          </label>

          <Button
            type="submit"
            variant="primary"
            size="sm"
            isLoading={createMutation.isPending}
            disabled={createMutation.isPending}
          >
            <Plus className="h-3.5 w-3.5" aria-hidden="true" />
            Lưu ghi chú
          </Button>
        </div>

        {formError && (
          <Alert type="error" title="Không thể lưu ghi chú">
            {formError}
          </Alert>
        )}
      </form>

      {notesQuery.isLoading && (
        <div className="space-y-2.5" aria-label="Đang tải ghi chú cá nhân">
          <SkeletonLoader className="h-16 w-full" />
          <SkeletonLoader className="h-16 w-full" />
        </div>
      )}

      {notesQuery.isError && (
        <Alert type="error" title="Không thể tải ghi chú cá nhân">
          <div className="space-y-2.5">
            <p>{getListeningErrorMessage(notesQuery.error)}</p>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => void notesQuery.refetch()}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Thử lại
            </Button>
          </div>
        </Alert>
      )}

      {!notesQuery.isLoading && !notesQuery.isError && notes.length === 0 && (
        <EmptyState
          icon={StickyNote}
          title="Chưa có ghi chú cá nhân nào"
          description="Hãy nhập ghi chú phía trên để lưu lại từ mới hoặc đoạn nghe quan trọng theo mốc thời gian."
        />
      )}

      {!notesQuery.isLoading && !notesQuery.isError && notes.length > 0 && (
        <ul className="space-y-2.5 max-h-96 overflow-y-auto pr-1" aria-label="Danh sách ghi chú cá nhân">
          {notes.map((note) => {
            const isEditing = editingNoteId === note.noteId;
            return (
              <li
                key={note.noteId}
                className="rounded-md border border-border bg-surface p-3.5 space-y-2"
              >
                {isEditing ? (
                  <form
                    onSubmit={(e) => handleUpdateSubmit(e, note)}
                    className="space-y-2.5"
                  >
                    <div className="flex items-center justify-between text-xs text-ink-muted">
                      <span>Chỉnh sửa ghi chú</span>
                      <span className="font-mono">
                        {editBody.length} / {MAX_NOTE_CHARS}
                      </span>
                    </div>
                    <textarea
                      rows={3}
                      maxLength={MAX_NOTE_CHARS}
                      value={editBody}
                      onChange={(e) => setEditBody(e.target.value)}
                      disabled={updateMutation.isPending}
                      aria-label="Nội dung chỉnh sửa ghi chú"
                      className="w-full rounded-md border-[1.5px] border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                    />
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <label className="inline-flex items-center gap-2 text-xs font-medium text-foreground">
                        <input
                          type="checkbox"
                          checked={editPositionMs !== null}
                          onChange={(e) =>
                            setEditPositionMs(
                              e.target.checked
                                ? (note.positionMs ?? Math.max(0, Math.round(getCurrentTime() * 1000)))
                                : null
                            )
                          }
                        />
                        <span>
                          {editPositionMs !== null
                            ? `Giữ mốc ${formatTimeMs(editPositionMs)}`
                            : 'Không gắn mốc thời gian'}
                        </span>
                      </label>
                      <div className="flex items-center gap-2">
                        <Button
                          type="button"
                          variant="ghost"
                          size="sm"
                          onClick={() => setEditingNoteId(null)}
                          disabled={updateMutation.isPending}
                        >
                          Hủy
                        </Button>
                        <Button
                          type="submit"
                          variant="primary"
                          size="sm"
                          isLoading={updateMutation.isPending}
                          disabled={updateMutation.isPending}
                        >
                          Cập nhật
                        </Button>
                      </div>
                    </div>

                    {editError && (
                      <Alert type="error" title="Không thể cập nhật ghi chú">
                        <div className="space-y-2">
                          <p>{editError}</p>
                          {editStale && (
                            <Button
                              type="button"
                              variant="outline"
                              size="sm"
                              onClick={() => {
                                void notesQuery.refetch().then(() => {
                                  setEditingNoteId(null);
                                  setEditError(null);
                                  setEditStale(false);
                                });
                              }}
                            >
                              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                              Tải lại ghi chú mới nhất
                            </Button>
                          )}
                        </div>
                      </Alert>
                    )}
                  </form>
                ) : (
                  <>
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="flex items-center gap-2">
                        {note.positionMs !== null && (
                          <button
                            type="button"
                            onClick={() => onSeek(note.positionMs! / 1000)}
                            aria-label={`Tua tới mốc ${formatTimeMs(note.positionMs)}`}
                            className="inline-flex items-center gap-1 rounded-sm border border-border bg-primary-light px-2 py-0.5 font-mono text-xs font-bold text-foreground hover:bg-primary transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                          >
                            <Clock className="h-3 w-3" aria-hidden="true" />
                            {formatTimeMs(note.positionMs)}
                          </button>
                        )}
                        <span className="text-[11px] text-ink-muted">
                          {formatListeningDate(note.updatedAt)}
                        </span>
                      </div>

                      <div className="flex items-center gap-1">
                        <Button
                          type="button"
                          variant="ghost"
                          size="sm"
                          onClick={() => startEditing(note)}
                          aria-label={`Sửa ghi chú`}
                        >
                          <Edit2 className="h-3.5 w-3.5" aria-hidden="true" />
                        </Button>
                        <Button
                          type="button"
                          variant="ghost"
                          size="sm"
                          disabled={deleteMutation.isPending}
                          onClick={() => deleteMutation.mutate(note.noteId)}
                          aria-label={`Xóa ghi chú`}
                        >
                          <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                        </Button>
                      </div>
                    </div>

                    <p className="text-sm text-foreground whitespace-pre-wrap break-words leading-relaxed">
                      {note.body}
                    </p>
                  </>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}
