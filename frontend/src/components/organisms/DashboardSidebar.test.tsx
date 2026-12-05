import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { BookOpen, FilePlus2, Headphones, LayoutDashboard, Upload } from 'lucide-react';
import { DashboardSidebar, NavItem } from './DashboardSidebar';
import { resolveActiveNavPath } from './navActive';

const teacherNavItems: NavItem[] = [
  { label: 'Bàn làm việc giảng viên', path: '/teacher/dashboard', icon: LayoutDashboard },
  { label: 'Kho đề thi của tôi', path: '/teacher/quizzes', icon: BookOpen },
  { label: 'Biên soạn đề mới', path: '/teacher/quizzes/new', icon: FilePlus2 },
  { label: 'Nhập gói đề thi', path: '/teacher/quizzes/import', icon: Upload },
  { label: 'Bài nghe', path: '/teacher/listening', icon: Headphones },
];

describe('resolveActiveNavPath', () => {
  it('matches exact /teacher/quizzes', () => {
    expect(resolveActiveNavPath('/teacher/quizzes', teacherNavItems, 'teacher')).toBe('/teacher/quizzes');
  });

  it('matches /teacher/quizzes/new to longest path', () => {
    expect(resolveActiveNavPath('/teacher/quizzes/new', teacherNavItems, 'teacher')).toBe('/teacher/quizzes/new');
  });

  it('matches /teacher/quizzes/import and nested subpaths to Nhập gói đề thi', () => {
    expect(resolveActiveNavPath('/teacher/quizzes/import', teacherNavItems, 'teacher')).toBe('/teacher/quizzes/import');
    expect(resolveActiveNavPath('/teacher/quizzes/import/batch-1', teacherNavItems, 'teacher')).toBe('/teacher/quizzes/import');
  });

  it('matches /teacher/quizzes/<id>/edit to Kho đề thi của tôi', () => {
    expect(resolveActiveNavPath('/teacher/quizzes/quiz-123/edit', teacherNavItems, 'teacher')).toBe('/teacher/quizzes');
  });

  it('matches /teacher/listening/new and /teacher/listening/<id>/edit to Bài nghe', () => {
    expect(resolveActiveNavPath('/teacher/listening/new', teacherNavItems, 'teacher')).toBe('/teacher/listening');
    expect(resolveActiveNavPath('/teacher/listening/audio-1/edit', teacherNavItems, 'teacher')).toBe('/teacher/listening');
  });

  it('matches /teacher/dashboard only on exact match', () => {
    expect(resolveActiveNavPath('/teacher/dashboard', teacherNavItems, 'teacher')).toBe('/teacher/dashboard');
    expect(resolveActiveNavPath('/teacher/dashboard/x', teacherNavItems, 'teacher')).toBeNull();
  });

  it('matches learner listening routes', () => {
    const learnerItems = [
      { path: '/learner/dashboard' },
      { path: '/learner/listening' },
    ];
    expect(resolveActiveNavPath('/learner/listening/new', learnerItems, 'learner')).toBe('/learner/listening');
    expect(resolveActiveNavPath('/learner/listening/track-42', learnerItems, 'learner')).toBe('/learner/listening');
  });

  it('matches admin listening route', () => {
    const adminItems = [
      { path: '/admin/dashboard' },
      { path: '/admin/listening' },
    ];
    expect(resolveActiveNavPath('/admin/listening', adminItems, 'admin')).toBe('/admin/listening');
  });

  it('does not match /teacher/quizzes-archive to /teacher/quizzes (requires slash boundary)', () => {
    expect(resolveActiveNavPath('/teacher/quizzes-archive', teacherNavItems, 'teacher')).toBeNull();
  });

  it('falls back to parent prefix when import item is hidden (no content:write)', () => {
    const restrictedItems = teacherNavItems.filter((item) => item.path !== '/teacher/quizzes/import');
    expect(resolveActiveNavPath('/teacher/quizzes/import', restrictedItems, 'teacher')).toBe('/teacher/quizzes');
  });
});

describe('DashboardSidebar', () => {
  it('highlights only one nav item with aria-current="page" at /teacher/quizzes/new', () => {
    render(
      <MemoryRouter initialEntries={['/teacher/quizzes/new']}>
        <DashboardSidebar
          workspaceRole="teacher"
          brandSubtitle="Giảng viên"
          navItems={teacherNavItems}
        />
      </MemoryRouter>
    );

    const activeLinks = screen
      .getAllByRole('link')
      .filter((el) => el.getAttribute('aria-current') === 'page');

    expect(activeLinks).toHaveLength(1);
    expect(activeLinks[0]).toHaveTextContent('Biên soạn đề mới');
  });
});
