import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { QueryClient, QueryClientProvider, focusManager } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  extractExerciseAttemptError,
  getExerciseAttempt,
  startExerciseAttempt,
  submitExerciseAttempt,
} from '@/api/listeningExercises';
import { ExerciseResultPage } from '@/pages/learner/listening/ExerciseResultPage';

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: { userId: 'u1', email: 'learner@test.local', roles: ['LEARNER'] },
    isAuthenticated: true,
    hasPermission: () => true,
  }),
}));

const FIXTURE_DIR = resolve(__dirname, '../../../tests/fixtures/listening/public');

function loadFixture<T>(filename: string): T {
  const raw = readFileSync(resolve(FIXTURE_DIR, filename), 'utf-8');
  return JSON.parse(raw) as T;
}

describe('PUBLIC-CONSUMER: listeningExercises HTTP contract & X44 cache purge with public fixtures', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('parses public in-progress, submit-summary, and submitted-detail fixtures without leaking answers in IN_PROGRESS', async () => {
    const inProgressFixture = loadFixture<Record<string, unknown>>('attempt-in-progress.json');
    const submitSummaryFixture = loadFixture<Record<string, unknown>>('attempt-submit-summary.json');
    const submittedDetailFixture = loadFixture<Record<string, unknown>>('attempt-submitted-detail.json');

    const fetchMock = vi.fn()
      .mockResolvedValueOnce(Response.json(inProgressFixture, { status: 201 }))
      .mockResolvedValueOnce(Response.json(inProgressFixture, { status: 200 }))
      .mockResolvedValueOnce(Response.json(submitSummaryFixture, { status: 200 }))
      .mockResolvedValueOnce(Response.json(submittedDetailFixture, { status: 200 }));

    vi.stubGlobal('fetch', fetchMock);

    const started = await startExerciseAttempt('00000000-0000-4000-8000-000000000010');
    expect(started.created).toBe(true);
    expect(started.attempt.status).toBe('IN_PROGRESS');
    expect(started.attempt.attemptId).toBe(inProgressFixture.attemptId);
    expect(started.attempt.questions).toHaveLength(1);
    expect(started.attempt.questions[0]).not.toHaveProperty('chosen');
    expect(started.attempt.questions[0]).not.toHaveProperty('correctChoice');
    expect(started.attempt.questions[0]).not.toHaveProperty('isCorrect');
    expect(started.attempt.questions[0]).not.toHaveProperty('explanation');

    const inProgress = await getExerciseAttempt(String(inProgressFixture.attemptId));
    expect(inProgress.status).toBe('IN_PROGRESS');
    expect(inProgress.questions[0]).not.toHaveProperty('chosen');
    expect(inProgress.questions[0]).not.toHaveProperty('correctChoice');
    expect(inProgress.questions[0]).not.toHaveProperty('isCorrect');
    expect(inProgress.questions[0]).not.toHaveProperty('explanation');

    const summary = await submitExerciseAttempt(String(inProgressFixture.attemptId), {
      answers: [{ position: 1, choice: 'A' }],
    });
    expect(summary).toEqual(submitSummaryFixture);
    expect(summary).not.toHaveProperty('questions');

    const submitted = await getExerciseAttempt(String(submittedDetailFixture.attemptId));
    expect(submitted.status).toBe('SUBMITTED');
    if (submitted.status === 'SUBMITTED') {
      expect(submitted.questions[0].chosen).toBe('A');
      expect(submitted.questions[0].correctChoice).toBe('A');
      expect(submitted.questions[0].isCorrect).toBe(true);
      expect(submitted.questions[0].explanation).toBe('Listen for the location.');
    }
  });

  it.each([
    [401, 'error-401.json', 'UNAUTHORIZED'],
    [404, 'error-404.json', 'NOT_FOUND'],
    [503, 'error-503.json', 'DEPENDENCY_UNAVAILABLE'],
  ])('AT-X44: maps %s fixture error and purges cached submitted answers on revalidation', async (status, errorFile, expectedCode) => {
    const submittedDetailFixture = loadFixture<Record<string, unknown>>('attempt-submitted-detail.json');
    const errorFixture = loadFixture<{ code: string; message: string }>(errorFile);
    const attemptId = String(submittedDetailFixture.attemptId);

    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.includes(`/attempts/${encodeURIComponent(attemptId)}`)) {
        if (fetchMock.mock.calls.filter(([u]) => String(u).includes(`/attempts/${encodeURIComponent(attemptId)}`)).length === 1) {
          return Promise.resolve(Response.json(submittedDetailFixture, { status: 200 }));
        }
        return Promise.resolve(Response.json(errorFixture, { status }));
      }
      if (url.includes('/attempts')) {
        return Promise.resolve(Response.json({ items: [], total: 0, page: 0, size: 20 }, { status: 200 }));
      }
      return Promise.reject(new Error(`Unexpected fetch URL: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    const client = new QueryClient({
      defaultOptions: {
        queries: { retry: false, gcTime: Infinity },
      },
    });

    render(
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={[`/learner/listening/exercises/attempts/${attemptId}`]}>
          <Routes>
            <Route
              path="/learner/listening/exercises/attempts/:attemptId"
              element={<ExerciseResultPage />}
            />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByText(/Listen for the location\./)).toBeInTheDocument();

    await act(async () => {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
    });

    await waitFor(() => {
      expect(screen.queryByText(/Listen for the location\./)).not.toBeInTheDocument();
    });
    expect(await screen.findByRole('alert')).toBeInTheDocument();

    const parsedError = extractExerciseAttemptError(
      await getExerciseAttempt(attemptId).catch((err: unknown) => err),
    );
    expect(parsedError).toMatchObject({ status, code: expectedCode });
  });
});
