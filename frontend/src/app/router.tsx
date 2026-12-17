import { lazy, Suspense } from 'react';
import { createBrowserRouter, Navigate } from 'react-router-dom';
import { PublicLayout } from '@/layouts/PublicLayout';
import { LearnerLayout } from '@/layouts/LearnerLayout';
import { TeacherLayout } from '@/layouts/TeacherLayout';
import { AdminLayout } from '@/layouts/AdminLayout';
import { ExamLayout } from '@/layouts/ExamLayout';

import { ProtectedRoute } from '@/components/navigation/ProtectedRoute';
import { RoleGuard } from '@/components/navigation/RoleGuard';
import { PageLoading } from '@/components/feedback/PageLoading';

// Route-level Lazy Loading for bundle optimization & code splitting
const LandingPage = lazy(() => import('@/pages/public/LandingPage').then(m => ({ default: m.LandingPage })));
const DesignSystemPreview = lazy(() => import('@/pages/DesignSystemPreview').then(m => ({ default: m.DesignSystemPreview })));
const CatalogPage = lazy(() => import('@/pages/public/CatalogPage').then(m => ({ default: m.CatalogPage })));
const QuizDetailPage = lazy(() => import('@/pages/public/QuizDetailPage').then(m => ({ default: m.QuizDetailPage })));
const ListeningCatalogPage = lazy(() => import('@/pages/public/listening/ListeningCatalogPage').then(m => ({ default: m.ListeningCatalogPage })));
const ListeningCatalogDetailPage = lazy(() => import('@/pages/public/listening/ListeningCatalogDetailPage').then(m => ({ default: m.ListeningCatalogDetailPage })));
const PricingPage = lazy(() => import('@/pages/public/PricingPage').then(m => ({ default: m.PricingPage })));
const LoginPage = lazy(() => import('@/pages/public/LoginPage').then(m => ({ default: m.LoginPage })));
const RegisterPage = lazy(() => import('@/pages/public/RegisterPage').then(m => ({ default: m.RegisterPage })));
const ForbiddenPage = lazy(() => import('@/pages/public/ForbiddenPage').then(m => ({ default: m.ForbiddenPage })));
const NotFoundPage = lazy(() => import('@/pages/public/NotFoundPage').then(m => ({ default: m.NotFoundPage })));

const LearnerDashboardPage = lazy(() => import('@/pages/learner/LearnerDashboardPage').then(m => ({ default: m.LearnerDashboardPage })));
const VocabularyLibraryPage = lazy(() => import('@/pages/learner/VocabularyLibraryPage').then(m => ({ default: m.VocabularyLibraryPage })));
const VocabularyDeckDetailPage = lazy(() => import('@/pages/learner/VocabularyDeckDetailPage').then(m => ({ default: m.VocabularyDeckDetailPage })));
const FlashcardStudyPage = lazy(() => import('@/pages/learner/FlashcardStudyPage').then(m => ({ default: m.FlashcardStudyPage })));
const FlashcardPreviewPage = lazy(() => import('@/pages/learner/FlashcardPreviewPage').then(m => ({ default: m.FlashcardPreviewPage })));
const ListeningLibraryPage = lazy(() => import('@/pages/learner/listening/ListeningLibraryPage').then(m => ({ default: m.ListeningLibraryPage })));
const ListeningNewPage = lazy(() => import('@/pages/learner/listening/ListeningNewPage').then(m => ({ default: m.ListeningNewPage })));
const ListeningPlayerPage = lazy(() => import('@/pages/learner/listening/ListeningPlayerPage').then(m => ({ default: m.ListeningPlayerPage })));
const ListeningExercisePage = lazy(() => import('@/pages/learner/listening/ListeningExercisePage').then(m => ({ default: m.ListeningExercisePage })));
const ExerciseResultPage = lazy(() => import('@/pages/learner/listening/ExerciseResultPage').then(m => ({ default: m.ExerciseResultPage })));
const ListeningStatsPage = lazy(() => import('@/pages/learner/listening/ListeningStatsPage').then(m => ({ default: m.ListeningStatsPage })));
const ExamHistoryPage = lazy(() => import('@/pages/learner/ExamHistoryPage').then(m => ({ default: m.ExamHistoryPage })));
const ExamResultDetailPage = lazy(() => import('@/pages/learner/ExamResultDetailPage').then(m => ({ default: m.ExamResultDetailPage })));
const ProfilePage = lazy(() => import('@/pages/learner/ProfilePage').then(m => ({ default: m.ProfilePage })));
const MembershipPage = lazy(() => import('@/pages/learner/MembershipPage').then(m => ({ default: m.MembershipPage })));
const ChatPage = lazy(() => import('@/pages/learner/ChatPage').then(m => ({ default: m.ChatPage })));

const TeacherDashboardPage = lazy(() => import('@/pages/teacher/TeacherDashboardPage').then(m => ({ default: m.TeacherDashboardPage })));
const TeacherQuizzesPage = lazy(() => import('@/pages/teacher/TeacherQuizzesPage').then(m => ({ default: m.TeacherQuizzesPage })));
const TeacherExamImportPage = lazy(() => import('@/pages/teacher/TeacherExamImportPage').then(m => ({ default: m.TeacherExamImportPage })));
const TeacherListeningPage = lazy(() => import('@/pages/teacher/listening/TeacherListeningPage').then(m => ({ default: m.TeacherListeningPage })));
const TeacherListeningEditorPage = lazy(() => import('@/pages/teacher/listening/TeacherListeningEditorPage').then(m => ({ default: m.TeacherListeningEditorPage })));
const TeacherVocabularyListPage = lazy(() => import('@/pages/teacher/vocabulary/TeacherVocabularyListPage').then(m => ({ default: m.TeacherVocabularyListPage })));
const TeacherVocabularyCreatePage = lazy(() => import('@/pages/teacher/vocabulary/TeacherVocabularyCreatePage').then(m => ({ default: m.TeacherVocabularyCreatePage })));
const TeacherVocabularyDetailPage = lazy(() => import('@/pages/teacher/vocabulary/TeacherVocabularyDetailPage').then(m => ({ default: m.TeacherVocabularyDetailPage })));
const QuizCreatePage = lazy(() => import('@/pages/teacher/QuizCreatePage').then(m => ({ default: m.QuizCreatePage })));
const QuizEditPage = lazy(() => import('@/pages/teacher/QuizEditPage').then(m => ({ default: m.QuizEditPage })));

const AdminDashboardPage = lazy(() => import('@/pages/admin/AdminDashboardPage').then(m => ({ default: m.AdminDashboardPage })));
const AdminUsersPage = lazy(() => import('@/pages/admin/AdminUsersPage').then(m => ({ default: m.AdminUsersPage })));
const AdminQuizzesPage = lazy(() => import('@/pages/admin/AdminQuizzesPage').then(m => ({ default: m.AdminQuizzesPage })));
const AdminListeningPage = lazy(() => import('@/pages/admin/listening/AdminListeningPage').then(m => ({ default: m.AdminListeningPage })));
const AdminVocabularyListPage = lazy(() => import('@/pages/admin/AdminVocabularyListPage').then(m => ({ default: m.AdminVocabularyListPage })));
const AdminVocabularyDetailPage = lazy(() => import('@/pages/admin/AdminVocabularyDetailPage').then(m => ({ default: m.AdminVocabularyDetailPage })));

const ExamScreenPage = lazy(() => import('@/pages/exam/ExamScreenPage').then(m => ({ default: m.ExamScreenPage })));

export const router = createBrowserRouter([
  // Public routes
  {
    path: '/',
    element: (
      <Suspense fallback={<PageLoading />}>
        <PublicLayout />
      </Suspense>
    ),
    children: [
      { index: true, element: <LandingPage /> },
      {
        path: 'preview',
        element: import.meta.env.DEV ? <DesignSystemPreview /> : <Navigate to="/" replace />,
      },
      { path: 'quizzes', element: <CatalogPage /> },
      { path: 'quizzes/:id', element: <QuizDetailPage /> },
      { path: 'listening', element: <ListeningCatalogPage /> },
      { path: 'listening/:lessonId', element: <ListeningCatalogDetailPage /> },
      { path: 'pricing', element: <PricingPage /> },
      { path: 'login', element: <LoginPage /> },
      { path: 'register', element: <RegisterPage /> },
      { path: '403', element: <ForbiddenPage /> },
      { path: '404', element: <NotFoundPage /> },
    ],
  },

  // Learner routes (requires authentication)
  {
    path: '/learner',
    element: (
      <ProtectedRoute>
        <Suspense fallback={<PageLoading />}>
          <LearnerLayout />
        </Suspense>
      </ProtectedRoute>
    ),
    children: [
      { index: true, element: <Navigate to="/learner/dashboard" replace /> },
      { path: 'dashboard', element: <LearnerDashboardPage /> },
      { path: 'vocabulary', element: <VocabularyLibraryPage /> },
      { path: 'vocabulary/decks/:deckId', element: <VocabularyDeckDetailPage /> },
      { path: 'vocabulary/study', element: <FlashcardStudyPage /> },
      { path: 'vocabulary/preview/:deckId', element: <FlashcardPreviewPage /> },
      { path: 'listening', element: <ListeningLibraryPage /> },
      { path: 'listening/new', element: <ListeningNewPage /> },
      { path: 'listening/stats', element: <ListeningStatsPage /> },
      { path: 'listening/exercises/attempts/:attemptId', element: <ExerciseResultPage /> },
      { path: 'listening/exercises/:lessonId', element: <ListeningExercisePage /> },
      { path: 'listening/:lessonId', element: <ListeningPlayerPage /> },
      { path: 'quizzes', element: <CatalogPage /> },
      { path: 'history', element: <ExamHistoryPage /> },
      { path: 'results/:attemptId', element: <ExamResultDetailPage /> },
      { path: 'membership', element: <MembershipPage /> },
      { path: 'chat', element: <ChatPage /> },
      { path: 'profile', element: <ProfilePage /> },
    ],
  },

  // Exam routes (fullscreen examination canvas)
  {
    path: '/exam',
    element: (
      <ProtectedRoute>
        <RoleGuard requiredPermission="assessment:submit">
          <Suspense fallback={<PageLoading />}>
            <ExamLayout />
          </Suspense>
        </RoleGuard>
      </ProtectedRoute>
    ),
    children: [
      { path: ':attemptId', element: <ExamScreenPage /> },
    ],
  },

  // Teacher routes (requires content:write or TEACHER role)
  {
    path: '/teacher',
    element: (
      <ProtectedRoute>
        <RoleGuard requiredRole="TEACHER">
          <Suspense fallback={<PageLoading />}>
            <TeacherLayout />
          </Suspense>
        </RoleGuard>
      </ProtectedRoute>
    ),
    children: [
      { index: true, element: <Navigate to="/teacher/dashboard" replace /> },
      { path: 'dashboard', element: <TeacherDashboardPage /> },
      { path: 'quizzes', element: <TeacherQuizzesPage /> },
      { path: 'quizzes/new', element: <QuizCreatePage /> },
      { path: 'quizzes/import/:importId?', element: <TeacherExamImportPage /> },
      { path: 'quizzes/:id/edit', element: <QuizEditPage /> },
      { path: 'listening', element: <TeacherListeningPage /> },
      { path: 'listening/new', element: <TeacherListeningEditorPage /> },
      { path: 'listening/:id/edit', element: <TeacherListeningEditorPage /> },
      { path: 'vocabulary', element: <TeacherVocabularyListPage /> },
      { path: 'vocabulary/new', element: <TeacherVocabularyCreatePage /> },
      { path: 'vocabulary/:deckId', element: <TeacherVocabularyDetailPage /> },
    ],
  },

  // Admin routes (requires rbac:manage or ADMIN role)
  {
    path: '/admin',
    element: (
      <ProtectedRoute>
        <RoleGuard requiredRole="ADMIN">
          <Suspense fallback={<PageLoading />}>
            <AdminLayout />
          </Suspense>
        </RoleGuard>
      </ProtectedRoute>
    ),
    children: [
      { index: true, element: <Navigate to="/admin/dashboard" replace /> },
      { path: 'dashboard', element: <AdminDashboardPage /> },
      { path: 'users', element: <AdminUsersPage /> },
      { path: 'quizzes', element: <AdminQuizzesPage /> },
      { path: 'listening', element: <AdminListeningPage /> },
      { path: 'vocabulary', element: <AdminVocabularyListPage /> },
      { path: 'vocabulary/:deckId', element: <AdminVocabularyDetailPage /> },
    ],
  },

  // Global fallback
  {
    path: '*',
    element: <Navigate to="/404" replace />,
  },
]);
