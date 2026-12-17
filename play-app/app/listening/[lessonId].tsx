import React, { useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { Button, LipButton, ProgressBar, Spinner, Text } from '@/components/atoms';
import { XpGainToast } from '@/components/molecules';
import { SubtitleMode } from '@/components/molecules';
import {
  ExerciseQuestionCard,
  ExerciseResultPanel,
  StudyHeader,
  SyncedTranscript,
  VideoPlayerPanel,
  WordLookupSheet,
} from '@/components/organisms';
import { VideoLessonTemplate } from '@/components/templates';
import { useAuth } from '@/features/auth/AuthContext';
import { useGameMe } from '@/features/game/useGameMe';
import { useListeningLesson } from '@/features/listening/useListeningLesson';
import { useWordLookup } from '@/features/vocabulary/useWordLookup';
import { useReduceMotion } from '@/lib/reduceMotion';
import { colors, spacing } from '@/theme';

export default function ListeningLessonScreen() {
  const { lessonId } = useLocalSearchParams<{ lessonId: string }>();
  const router = useRouter();
  const reduceMotion = useReduceMotion();
  const { userEmail } = useAuth();
  const { data: gameMe } = useGameMe();
  const [currentTimeMs, setCurrentTimeMs] = useState(0);
  const [subtitleMode, setSubtitleMode] = useState<SubtitleMode>('EN');
  const [seekTarget, setSeekTarget] = useState<{ ms: number; seq: number } | null>(null);
  const [pauseSeq, setPauseSeq] = useState(0);
  const wordLookup = useWordLookup();

  const {
    lesson,
    isLoading,
    errorMessage,
    refetchLesson,
    playback,
    playbackLoading,
    playbackError,
    refetchPlayback,
    transcriptSegments,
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
  } = useListeningLesson(lessonId ?? '');

  if (isLoading) {
    return (
      <View style={styles.centered}>
        <Spinner size="large" />
        <Text variant="caption" style={{ color: colors.mutedForeground }}>
          Đang tải bài nghe...
        </Text>
      </View>
    );
  }

  if (errorMessage || !lesson) {
    return (
      <View style={styles.centered}>
        <Text variant="body" style={{ color: colors.destructive }}>
          {errorMessage ?? 'Không tìm thấy bài nghe.'}
        </Text>
        <Button label="Thử lại" onPress={() => void refetchLesson()} variant="outline" />
        <Button label="Quay lại" onPress={() => router.back()} variant="outline" />
      </View>
    );
  }

  const displayName = userEmail ? userEmail.split('@')[0] : 'Học viên';

  const header = (
    <StudyHeader
      displayName={displayName}
      level={gameMe?.level ?? 1}
      totalXp={gameMe?.totalXp ?? 0}
      xpIntoLevel={gameMe?.xpIntoLevel ?? 0}
      xpForNextLevel={gameMe?.xpForNextLevel ?? 100}
      currentStreak={gameMe?.currentStreak ?? 0}
    />
  );

  const player = (
    <VideoPlayerPanel
      sourceType={lesson.source.type}
      title={lesson.title}
      youtubeVideoId={lesson.source.youtubeVideoId}
      streamUrl={playback?.stream?.url ?? null}
      cookieHeader={playback?.cookieHeader}
      playbackLoading={playbackLoading}
      playbackError={playbackError}
      onRetryPlayback={() => void refetchPlayback()}
      transcriptSegments={transcriptSegments}
      currentTimeMs={currentTimeMs}
      onTimeUpdate={setCurrentTimeMs}
      onSelectTranscriptTime={(ms) => setCurrentTimeMs(ms)}
      reduceMotion={reduceMotion}
      renderTranscript={false}
      subtitleMode={subtitleMode}
      onSubtitleModeChange={setSubtitleMode}
      externalSeek={seekTarget}
      externalPauseSeq={pauseSeq}
    />
  );

  const transcriptSection = (
    <View style={styles.playerSection}>
      <Text variant="h2" accessibilityRole="header">
        {lesson.title}
      </Text>
      <SyncedTranscript
        segments={transcriptSegments}
        currentTimeMs={currentTimeMs}
        subtitleMode={subtitleMode}
        reduceMotion={reduceMotion}
        onSelectTime={
          lesson.source.type === 'UPLOAD'
            ? (ms) => {
                setCurrentTimeMs(ms);
                setSeekTarget((prev) => ({ ms, seq: (prev?.seq ?? 0) + 1 }));
              }
            : undefined
        }
        onWordPress={(word) => {
          setPauseSeq((seq) => seq + 1);
          wordLookup.openLookup(word);
        }}
      />
    </View>
  );

  const renderExerciseSection = () => {
    if (gradedResult) {
      return (
        <ExerciseResultPanel
          correctCount={gradedResult.correctCount}
          totalQuestions={gradedResult.totalQuestions}
          scorePercent={gradedResult.scorePercent}
          questions={gradedResult.questions}
          reduceMotion={reduceMotion}
          onRetry={() => void startExercise()}
          onBackToLibrary={() => router.back()}
        />
      );
    }

    if (attempt) {
      const answeredCount = Object.keys(answers).length;
      return (
        <View style={styles.exerciseBox}>
          <Text variant="h2">Bài tập nghe</Text>
          <ProgressBar
            value={answeredCount}
            max={attempt.totalQuestions}
            accessibilityLabel={`Đã trả lời ${answeredCount}/${attempt.totalQuestions} câu`}
          />
          {exerciseError ? (
            <Text variant="body" style={{ color: colors.destructive }}>
              {exerciseError}
            </Text>
          ) : null}
          {attempt.questions.map((q) => (
            <ExerciseQuestionCard
              key={q.position}
              position={q.position}
              totalQuestions={attempt.totalQuestions}
              prompt={q.prompt}
              options={q.options}
              selectedChoice={answers[q.position] ?? null}
              disabled={isSubmitting}
              onSelectChoice={(choice) => selectAnswer(q.position, choice)}
            />
          ))}
          <LipButton
            accessibilityLabel={isSubmitting ? 'Đang nộp bài' : 'Nộp bài'}
            onPress={() => void submitExercise()}
            disabled={isSubmitting}
          >
            <Text
              variant="label"
              style={{ color: isSubmitting ? colors.inkPrimary : colors.primaryForeground }}
            >
              {isSubmitting ? 'ĐANG NỘP BÀI...' : 'NỘP BÀI'}
            </Text>
          </LipButton>
        </View>
      );
    }

    return (
      <View style={styles.exerciseBox}>
        <Text variant="h2">Bài tập nghe</Text>
        {exerciseError ? (
          <Text variant="body" style={{ color: colors.destructive }}>
            {exerciseError}
          </Text>
        ) : null}
        {lesson.exercises?.available ? (
          <LipButton
            accessibilityLabel={exerciseLoading ? 'Đang tạo bài tập' : 'Làm bài tập'}
            onPress={() => void startExercise()}
            disabled={exerciseLoading}
          >
            <Text
              variant="label"
              style={{ color: exerciseLoading ? colors.inkPrimary : colors.primaryForeground }}
            >
              {exerciseLoading ? 'ĐANG TẠO BÀI TẬP...' : 'LÀM BÀI TẬP (+XP)'}
            </Text>
          </LipButton>
        ) : (
          <Text variant="caption" style={{ color: colors.mutedForeground }}>
            Bài nghe này chưa có bài tập trắc nghiệm. Chép chính tả (Dictation): Sắp có (0 XP).
          </Text>
        )}
      </View>
    );
  };

  return (
    <>
      <VideoLessonTemplate
        header={header}
        player={player}
        transcriptSection={transcriptSection}
        exerciseSection={renderExerciseSection()}
        toast={
          xpToast ? (
            <XpGainToast
              xpDelta={xpToast.xpDelta}
              leveledUpTo={xpToast.leveledUp ? (gameMe?.level ?? null) : null}
              reduceMotion={reduceMotion}
            />
          ) : null
        }
      />
      <WordLookupSheet
        visible={wordLookup.isOpen}
        onClose={wordLookup.closeLookup}
        word={wordLookup.selectedWord ?? ''}
        isLoading={wordLookup.isLoading}
        isNotFound={wordLookup.isNotFound}
        errorMessage={wordLookup.errorMessage}
        canRetry={wordLookup.canRetry}
        onRetry={() => void wordLookup.retry()}
        card={wordLookup.card}
        isSaving={wordLookup.isSaving}
        saveError={wordLookup.saveError}
        onSave={() => void wordLookup.saveCard()}
        reduceMotion={reduceMotion}
      />
    </>
  );
}

const styles = StyleSheet.create({
  centered: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    padding: spacing.lg,
    gap: spacing.md,
    backgroundColor: colors.background,
  },
  exerciseBox: {
    gap: spacing.md,
  },
  playerSection: {
    gap: spacing.sm,
  },
});
