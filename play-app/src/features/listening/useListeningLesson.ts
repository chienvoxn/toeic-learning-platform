import { useCallback, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { GAME_ME_QUERY_KEY } from '@/features/game/useGameMe';
import {
  ApiClientError,
  fetchGameMe,
  getExerciseAttempt,
  getListeningLesson,
  getListeningTranscript,
  mapListeningError,
  startExerciseAttempt,
  startLessonPlayback,
  submitExerciseAttempt,
  type ExerciseChoice,
  type ExerciseInProgressAttempt,
  type ExerciseSubmittedAttempt,
  type GameMeResponse,
} from '@/api';

function delay(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export function useListeningLesson(lessonId: string) {
  const queryClient = useQueryClient();
  const submittingRef = useRef(false);
  const submittedAttemptIdRef = useRef<string | null>(null);

  const [attempt, setAttempt] = useState<ExerciseInProgressAttempt | null>(null);
  const [gradedResult, setGradedResult] = useState<ExerciseSubmittedAttempt | null>(null);
  const [answers, setAnswers] = useState<Record<number, ExerciseChoice | null>>({});
  const [exerciseLoading, setExerciseLoading] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [exerciseError, setExerciseError] = useState<string | null>(null);
  const [xpToast, setXpToast] = useState<{ xpDelta: number; leveledUp: boolean } | null>(null);

  const lessonQuery = useQuery({
    queryKey: ['listening-lesson', lessonId],
    queryFn: () => getListeningLesson(lessonId),
    enabled: Boolean(lessonId),
    retry: (failureCount, error) =>
      error instanceof ApiClientError && error.status === 503 && failureCount < 2,
  });

  const lesson = lessonQuery.data ?? null;
  const isUpload = lesson?.source.type === 'UPLOAD';

  const playbackQuery = useQuery({
    queryKey: ['listening-playback', lessonId],
    queryFn: () => startLessonPlayback(lessonId),
    enabled: Boolean(lessonId) && isUpload,
    retry: (failureCount, error) =>
      error instanceof ApiClientError && error.status === 503 && failureCount < 2,
  });

  const transcriptQuery = useQuery({
    queryKey: ['listening-transcript', lessonId],
    queryFn: () => getListeningTranscript(lessonId),
    enabled: Boolean(lessonId) && Boolean(lesson?.transcript?.available),
    retry: false,
  });

  const startExercise = useCallback(async () => {
    if (!lessonId) return;
    setExerciseLoading(true);
    setExerciseError(null);
    setGradedResult(null);
    setAnswers({});
    setXpToast(null);
    submittedAttemptIdRef.current = null;
    try {
      const started = await startExerciseAttempt(lessonId);
      setAttempt(started);
    } catch (err) {
      setExerciseError(mapListeningError(err));
    } finally {
      setExerciseLoading(false);
    }
  }, [lessonId]);

  const selectAnswer = useCallback((position: number, choice: ExerciseChoice) => {
    setAnswers((prev) => ({ ...prev, [position]: choice }));
  }, []);

  const refreshGameMeWithRetry = useCallback(
    async (prevGame: GameMeResponse | undefined) => {
      const prevXp = prevGame?.totalXp ?? 0;
      const prevLevel = prevGame?.level ?? 1;

      for (let i = 0; i < 3; i += 1) {
        try {
          const latest = await fetchGameMe();
          queryClient.setQueryData(GAME_ME_QUERY_KEY, latest);
          if (latest.totalXp > prevXp) {
            setXpToast({
              xpDelta: latest.totalXp - prevXp,
              leveledUp: latest.level > prevLevel,
            });
            return;
          }
        } catch {
          // Game API 404 or error must not break the exercise result screen
          return;
        }
        if (i < 2) {
          await delay(1500);
        }
      }
    },
    [queryClient]
  );

  const submitExercise = useCallback(async () => {
    if (!attempt || submittingRef.current) return;
    submittingRef.current = true;
    setIsSubmitting(true);
    setExerciseError(null);

    const prevGame = queryClient.getQueryData<GameMeResponse>(GAME_ME_QUERY_KEY);

    try {
      if (submittedAttemptIdRef.current !== attempt.attemptId) {
        const payload = {
          answers: attempt.questions.map((q) => ({
            position: q.position,
            choice: answers[q.position] ?? null,
          })),
        };
        await submitExerciseAttempt(attempt.attemptId, payload);
        submittedAttemptIdRef.current = attempt.attemptId;
      }

      let graded: ExerciseSubmittedAttempt | null = null;
      let lastGetError: unknown = null;
      for (let i = 0; i < 3; i += 1) {
        try {
          graded = await getExerciseAttempt(attempt.attemptId);
          break;
        } catch (err) {
          lastGetError = err;
          if (i < 2) {
            await delay(300);
          }
        }
      }
      if (!graded) {
        throw lastGetError;
      }

      setGradedResult(graded);
      setAttempt(null);
      submittedAttemptIdRef.current = null;
      await refreshGameMeWithRetry(prevGame);
    } catch (err) {
      setExerciseError(mapListeningError(err));
    } finally {
      submittingRef.current = false;
      setIsSubmitting(false);
    }
  }, [answers, attempt, queryClient, refreshGameMeWithRetry]);

  return {
    lesson,
    isLoading: lessonQuery.isLoading,
    errorMessage: lessonQuery.error ? mapListeningError(lessonQuery.error) : null,
    refetchLesson: lessonQuery.refetch,
    playback: playbackQuery.data ?? null,
    playbackLoading: isUpload ? playbackQuery.isLoading : false,
    playbackError:
      isUpload && playbackQuery.error ? mapListeningError(playbackQuery.error) : null,
    refetchPlayback: playbackQuery.refetch,
    transcriptSegments: transcriptQuery.data?.segments ?? [],
    attempt,
    gradedResult,
    answers,
    exerciseLoading,
    isSubmitting,
    exerciseError,
    xpToast,
    startExercise,
    selectAnswer,
    submitExercise,
  };
}
