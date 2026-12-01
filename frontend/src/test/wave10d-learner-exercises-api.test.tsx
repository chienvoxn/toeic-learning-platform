import { afterEach, expect, it, vi } from 'vitest';
import {
  extractExerciseAttemptError,
  getExerciseAttempt,
  getExerciseHistory,
  getExerciseStats,
  startExerciseAttempt,
  submitExerciseAttempt,
} from '@/api/listeningExercises';

const inProgress = {
  attemptId: 'attempt/1', status: 'IN_PROGRESS', expiresAt: '2026-12-02T00:00:00Z', totalQuestions: 1,
  questions: [{
    position: 1, prompt: 'Question', options: { A: 'One', B: 'Two', C: 'Three' },
    startMs: null, endMs: null, correctChoice: 'A', explanation: 'private answer',
  }],
};

afterEach(() => vi.unstubAllGlobals());

it('requests exercise endpoints with no-store and drops answer fields from in-progress and submit payloads', async () => {
  const summary = {
    attemptId: 'attempt/1', status: 'SUBMITTED', correctCount: 1, totalQuestions: 1,
    scorePercent: 100, submittedAt: '2026-12-01T00:00:00Z',
  };
  const fetchMock = vi.fn()
    .mockResolvedValueOnce(Response.json(inProgress, { status: 201 }))
    .mockResolvedValueOnce(Response.json(inProgress))
    .mockResolvedValueOnce(Response.json(inProgress))
    .mockResolvedValueOnce(Response.json({ ...summary, questions: inProgress.questions }))
    .mockResolvedValueOnce(Response.json({ items: [], total: 0, page: 2, size: 20 }))
    .mockResolvedValueOnce(Response.json({ attemptCount: 0 }));
  vi.stubGlobal('fetch', fetchMock);

  const started = await startExerciseAttempt('lesson/1');
  expect(started.created).toBe(true);
  expect(started.attempt.questions[0]).not.toHaveProperty('correctChoice');
  expect(started.attempt.questions[0]).not.toHaveProperty('explanation');
  expect((await startExerciseAttempt('lesson/1')).created).toBe(false);
  expect(await getExerciseAttempt('attempt/1')).toEqual(started.attempt);
  const answers = { answers: [{ position: 1, choice: 'A' as const }] };
  expect(await submitExerciseAttempt('attempt/1', answers)).toEqual(summary);
  await getExerciseHistory({ lessonId: 'lesson/1', page: 2 });
  await getExerciseStats();

  const base = '/api/v1/interactions/listening/exercises';
  expect(fetchMock.mock.calls.map(([path, options]) => [path, options.method ?? 'GET', options.cache])).toEqual([
    [`${base}/lessons/lesson%2F1/attempts`, 'POST', 'no-store'],
    [`${base}/lessons/lesson%2F1/attempts`, 'POST', 'no-store'],
    [`${base}/attempts/attempt%2F1`, 'GET', 'no-store'],
    [`${base}/attempts/attempt%2F1/submit`, 'POST', 'no-store'],
    [`${base}/attempts?lessonId=lesson%2F1&page=2`, 'GET', 'no-store'],
    [`${base}/stats/me`, 'GET', 'no-store'],
  ]);
});

it('reads Retry-After from the 429 response header', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json({ code: 'RATE_LIMITED' }, {
    status: 429, headers: { 'Retry-After': '45', 'Cache-Control': 'no-store' },
  })));
  const error: unknown = await startExerciseAttempt('lesson-1').catch((failure: unknown) => failure);
  expect(extractExerciseAttemptError(error)).toMatchObject({ status: 429, code: 'RATE_LIMITED', retryAfterSeconds: 45 });
});
