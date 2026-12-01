import { cleanup, render, screen } from '@testing-library/react';
import { matchRoutes, MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it } from 'vitest';
import { router } from '@/app/router';
import { CatalogLessonCard } from '@/features/listening/catalog/CatalogLessonCard';
import type { ComponentProps } from 'react';

const lesson: ComponentProps<typeof CatalogLessonCard>['lesson'] = {
  id: 'mau/01 ?',
  title: 'Cuộc họp',
  description: null,
  topic: 'OFFICE',
  level: 'INTERMEDIATE',
  source: { type: 'UPLOAD' },
  publishedAt: '2026-12-01T00:00:00Z',
  hasTranscript: false,
  hasLinkedQuiz: false,
};

afterEach(cleanup);

describe('Lối vào bài tập nghe', () => {
  it.each([
    ['có bài tập', { hasExercises: true }, true],
    ['không có bài tập', { hasExercises: false }, false],
    ['thiếu trạng thái bài tập', {}, false],
  ] as const)('giữ lối xem bài nghe khi %s', (_, availability, hasEntry) => {
    render(<MemoryRouter><CatalogLessonCard lesson={{ ...lesson, ...availability }} /></MemoryRouter>);

    expect(screen.getByRole('link', { name: 'Xem bài nghe Cuộc họp' }))
      .toHaveAttribute('href', '/listening/mau%2F01%20%3F');

    const exerciseLink = screen.queryByRole('link', { name: 'Làm bài tập Cuộc họp' });
    if (hasEntry) {
      expect(exerciseLink).toHaveAttribute('href', '/learner/listening/exercises/mau%2F01%20%3F');
    } else {
      expect(exerciseLink).not.toBeInTheDocument();
    }
  });

  it.each([
    ['listening/exercises/mau-01', 'listening/exercises/:lessonId'],
    ['listening/exercises/attempts/att-01', 'listening/exercises/attempts/:attemptId'],
    ['listening/stats', 'listening/stats'],
    ['listening/new', 'listening/new'],
    ['listening/mau-01', 'listening/:lessonId'],
  ])('khớp tuyến learner %s', (pathname, expectedRoute) => {
    expect(matchRoutes(router.routes, `/learner/${pathname}`)?.at(-1)?.route.path)
      .toBe(expectedRoute);
  });
});
