import { describe, it, expect, vi, beforeEach } from 'vitest';
import {
  clearMediaPlayback,
  createLesson,
  createNote,
  deleteLesson,
  deleteMedia,
  deleteNote,
  extractListeningErrorPayload,
  getLesson,
  getLessonSummaries,
  getListeningErrorCode,
  getListeningErrorDetails,
  getMedia,
  getProgress,
  getQuota,
  getTranscript,
  listMyLessons,
  listMyMedia,
  listMyProgress,
  listNotes,
  putProgress,
  putTranscript,
  reserveUpload,
  startLessonPlayback,
  startMediaPlayback,
  updateLesson,
  updateNote,
} from '@/api/listening';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';

vi.mock('@/lib/api-client', () => ({
  apiRequest: vi.fn(),
  getAuthToken: vi.fn(() => 'mock-jwt'),
  setAuthToken: vi.fn(),
}));

describe('Wave 10B-3: Listening API client & error extraction', () => {
  const mockedApiRequest = vi.mocked(apiRequest);

  beforeEach(() => {
    vi.clearAllMocks();
    mockedApiRequest.mockResolvedValue({} as never);
  });

  it('calls Content media & quota endpoints with exact paths, methods, bodies, and encoded IDs', async () => {
    const rawId = 'media/123?a=1#frag';
    const encoded = encodeURIComponent(rawId);

    await getQuota();
    expect(mockedApiRequest).toHaveBeenLastCalledWith('/ms/v1/contents/listening/quota');

    const reserveBody = {
      fileName: 'lesson.mp4',
      sizeBytes: 1024,
      contentType: 'video/mp4',
    };
    await reserveUpload(reserveBody);
    expect(mockedApiRequest).toHaveBeenLastCalledWith('/ms/v1/contents/listening/media/uploads', {
      method: 'POST',
      body: JSON.stringify(reserveBody),
    });

    await getMedia(rawId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(`/ms/v1/contents/listening/media/${encoded}`);

    await deleteMedia(rawId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(`/ms/v1/contents/listening/media/${encoded}`, {
      method: 'DELETE',
    });

    await listMyMedia(2);
    expect(mockedApiRequest).toHaveBeenLastCalledWith('/ms/v1/contents/listening/media/mine?page=2');

    await startMediaPlayback(rawId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/ms/v1/contents/listening/media/${encoded}/playback`,
      { method: 'POST' }
    );

    await clearMediaPlayback(rawId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/ms/v1/contents/listening/media/${encoded}/playback`,
      { method: 'DELETE' }
    );
  });

  it('calls Content lesson & transcript endpoints with exact paths, methods, bodies, and encoded IDs', async () => {
    const rawLessonId = 'lesson/abc 123';
    const encoded = encodeURIComponent(rawLessonId);

    const createPayload = {
      scope: 'PRIVATE' as const,
      title: 'Meeting Notes',
      description: 'Team sync',
      sourceType: 'UPLOAD' as const,
      mediaId: 'm-1',
      rightsConfirmed: true,
    };
    await createLesson(createPayload);
    expect(mockedApiRequest).toHaveBeenLastCalledWith('/ms/v1/contents/listening/lessons', {
      method: 'POST',
      body: JSON.stringify(createPayload),
    });

    await listMyLessons({ scope: 'PRIVATE', status: 'PUBLISHED', page: 1 });
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      '/ms/v1/contents/listening/lessons/mine?scope=PRIVATE&status=PUBLISHED&page=1'
    );

    await getLesson(rawLessonId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/ms/v1/contents/listening/lessons/${encoded}`
    );

    const updatePayload = {
      version: 2,
      title: 'Updated Title',
      description: null,
      mediaId: 'm-2',
    };
    await updateLesson(rawLessonId, updatePayload);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/ms/v1/contents/listening/lessons/${encoded}`,
      {
        method: 'PUT',
        body: JSON.stringify(updatePayload),
      }
    );

    await deleteLesson(rawLessonId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/ms/v1/contents/listening/lessons/${encoded}`,
      { method: 'DELETE' }
    );

    await getTranscript(rawLessonId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/ms/v1/contents/listening/lessons/${encoded}/transcript`
    );

    const transcriptPayload = {
      version: 3,
      segments: [{ startMs: 0, endMs: 2500, text: 'Hello world' }],
    };
    await putTranscript(rawLessonId, transcriptPayload);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/ms/v1/contents/listening/lessons/${encoded}/transcript`,
      {
        method: 'PUT',
        body: JSON.stringify(transcriptPayload),
      }
    );

    await startLessonPlayback(rawLessonId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/ms/v1/contents/listening/lessons/${encoded}/playback`,
      { method: 'POST' }
    );
  });

  it('handles getLessonSummaries empty, encoded, and >50 IDs guard', async () => {
    expect(await getLessonSummaries([])).toEqual([]);
    expect(mockedApiRequest).not.toHaveBeenCalled();

    await getLessonSummaries(['id/1', 'id 2']);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      '/ms/v1/contents/listening/lessons/summaries?ids=id%2F1,id%202'
    );

    const fiftyOne = Array.from({ length: 51 }, (_, i) => `id-${i}`);
    await expect(getLessonSummaries(fiftyOne)).rejects.toMatchObject({
      status: 400,
    });
  });

  it('calls Interaction progress & notes endpoints with exact paths, methods, bodies, and encoded IDs', async () => {
    const rawLessonId = 'lesson/xyz';
    const rawNoteId = 'note/999?x';
    const encLesson = encodeURIComponent(rawLessonId);
    const encNote = encodeURIComponent(rawNoteId);

    const progressBody = {
      lastPositionMs: 12000,
      maxPositionMs: 24000,
      playbackRate: 1.25,
      ended: false,
    };
    await putProgress(rawLessonId, progressBody);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/api/v1/interactions/listening/progress/${encLesson}`,
      {
        method: 'PUT',
        body: JSON.stringify(progressBody),
      }
    );

    await getProgress(rawLessonId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/api/v1/interactions/listening/progress/${encLesson}`
    );

    await listMyProgress(3);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      '/api/v1/interactions/listening/progress/me?page=3'
    );

    await listNotes(rawLessonId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/api/v1/interactions/listening/lessons/${encLesson}/notes`
    );

    const createNoteBody = { positionMs: 5000, body: 'Key phrase' };
    await createNote(rawLessonId, createNoteBody);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/api/v1/interactions/listening/lessons/${encLesson}/notes`,
      {
        method: 'POST',
        body: JSON.stringify(createNoteBody),
      }
    );

    const updateNoteBody = { version: 1, positionMs: 6000, body: 'Updated phrase' };
    await updateNote(rawNoteId, updateNoteBody);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/api/v1/interactions/listening/notes/${encNote}`,
      {
        method: 'PUT',
        body: JSON.stringify(updateNoteBody),
      }
    );

    await deleteNote(rawNoteId);
    expect(mockedApiRequest).toHaveBeenLastCalledWith(
      `/api/v1/interactions/listening/notes/${encNote}`,
      { method: 'DELETE' }
    );
  });

  it('extracts code and details from ApiError.details and ApiError.data', () => {
    const realApiErr = new ApiError(409, 'Quota exceeded', {
      code: 'QUOTA_EXCEEDED',
      message: 'Quota exceeded',
      details: { limit: 'VIDEO_COUNT' },
    });
    expect(getListeningErrorCode(realApiErr)).toBe('QUOTA_EXCEEDED');
    expect(getListeningErrorDetails(realApiErr)).toEqual({ limit: 'VIDEO_COUNT' });

    const dataStyleErr = Object.assign(new ApiError(415, 'Invalid MP4'), {
      data: {
        code: 'INVALID_MP4',
        message: 'Invalid MP4',
        details: { reason: 'NO_MOOV' },
      },
    });
    expect(extractListeningErrorPayload(dataStyleErr)).toEqual({
      status: 415,
      code: 'INVALID_MP4',
      message: 'Invalid MP4',
      details: { reason: 'NO_MOOV' },
    });
  });
});
