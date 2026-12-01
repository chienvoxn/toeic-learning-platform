
import { extractListeningErrorPayload, getLesson, getTranscript, listMyCatalogLessons } from '@/api/listening';
import type { CatalogLessonDetail, LessonDetail, TranscriptSegment } from '@/types/listening';
import type { StudioMetadataValues } from './StudioMetadata';

export function isLessonNotFound(error: unknown) {
  const payload = extractListeningErrorPayload(error);
  return payload?.status === 404 || payload?.code === 'NOT_FOUND';
}

export function asOwnedCatalog(lesson: LessonDetail): CatalogLessonDetail | null {
  if (lesson.scope !== 'CATALOG' || !lesson.isOwner || lesson.status === 'DELETED') return null;
  // The existing shared LessonDetail type describes the original private response.
  const quiz: unknown = lesson.linkedQuiz;
  const linkedQuiz = quiz && typeof quiz === 'object'
    && 'quizId' in quiz && typeof quiz.quizId === 'string'
    && 'title' in quiz && typeof quiz.title === 'string'
    && 'part' in quiz && typeof quiz.part === 'number'
    ? { quizId: quiz.quizId, title: quiz.title, part: quiz.part }
    : null;
  return { ...lesson, scope: 'CATALOG', linkedQuiz };
}

export function isReadOnly(lesson: CatalogLessonDetail) {
  return lesson.status === 'ARCHIVED' || lesson.status === 'TAKEN_DOWN';
}

export interface StudioDocument {
  lesson: CatalogLessonDetail;
  segments: TranscriptSegment[];
  stale: boolean;
}

export async function loadStudioDocument(id: string): Promise<StudioDocument | null> {
  let lesson: CatalogLessonDetail | null;
  try {
    lesson = asOwnedCatalog(await getLesson(id));
  } catch (error) {
    if (!isLessonNotFound(error)) throw error;
    // TAKEN_DOWN is hidden from detail reads, including for its owner.
    for (let page = 0; ; page += 1) {
      const result = await listMyCatalogLessons({ status: 'TAKEN_DOWN', page });
      const found = result.items.find((item) => item.id === id && item.isOwner && item.status === 'TAKEN_DOWN');
      if (found) return { lesson: found, segments: [], stale: false };
      if (!result.items.length || (page + 1) * result.size >= result.total) return null;
    }
  }
  if (!lesson) return null;
  if (isReadOnly(lesson) || !lesson.transcript.available) return { lesson, segments: [], stale: false };
  const transcript = await getTranscript(id);
  return { lesson, segments: transcript.segments, stale: transcript.version !== lesson.version };
}

export function metadataDefaults(lesson?: CatalogLessonDetail): StudioMetadataValues {
  return {
    title: lesson?.title ?? '',
    description: lesson?.description ?? '',
    topic: lesson?.topic ?? '',
    level: lesson?.level ?? '',
    // Creation requires confirmation. The detail response does not return a rights field.
    rightsConfirmed: Boolean(lesson),
  };
}
