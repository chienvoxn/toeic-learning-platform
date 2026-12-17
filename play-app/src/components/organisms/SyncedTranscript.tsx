import React, { useEffect, useRef } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { Text } from '@/components/atoms';
import { SubtitleMode, TranscriptLine } from '@/components/molecules';
import { borderWidths, colors, radii, spacing } from '@/theme';

export interface TranscriptSegmentView {
  startMs: number;
  endMs: number;
  text: string;
  translation?: string;
}

export interface SyncedTranscriptProps {
  segments: TranscriptSegmentView[];
  currentTimeMs: number;
  subtitleMode?: SubtitleMode;
  reduceMotion?: boolean;
  onSelectTime?: (startMs: number) => void;
  onWordPress?: (word: string) => void;
}

export function findActiveSegmentIndex(
  segments: TranscriptSegmentView[],
  currentTimeMs: number
): number {
  return segments.findIndex(
    (seg) => currentTimeMs >= seg.startMs && currentTimeMs < seg.endMs
  );
}

export function SyncedTranscript({
  segments,
  currentTimeMs,
  subtitleMode = 'EN',
  reduceMotion = false,
  onSelectTime,
  onWordPress,
}: SyncedTranscriptProps) {
  const scrollRef = useRef<ScrollView | null>(null);
  const rowOffsetsRef = useRef<Record<number, number>>({});
  const activeIndex = findActiveSegmentIndex(segments, currentTimeMs);

  useEffect(() => {
    if (subtitleMode === 'OFF' || activeIndex < 0) return;
    const targetY = rowOffsetsRef.current[activeIndex];
    if (typeof targetY === 'number' && scrollRef.current?.scrollTo) {
      scrollRef.current.scrollTo({
        y: Math.max(0, targetY - spacing.md),
        animated: !reduceMotion,
      });
    }
  }, [activeIndex, reduceMotion, subtitleMode]);

  if (segments.length === 0) {
    return null;
  }

  if (subtitleMode === 'OFF') {
    return (
      <View style={styles.hiddenBox}>
        <Text variant="caption" style={{ color: colors.inkSecondary }}>
          Phụ đề đang tắt. Bật lại ở thanh điều khiển để xem transcript.
        </Text>
      </View>
    );
  }

  return (
    <View style={styles.container}>
      <Text variant="label" style={styles.heading}>
        Transcript đồng bộ
      </Text>
      <ScrollView
        ref={scrollRef}
        style={styles.scroll}
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator
        nestedScrollEnabled
      >
        {segments.map((seg, idx) => (
          <View
            key={`${seg.startMs}-${idx}`}
            onLayout={(e) => {
              rowOffsetsRef.current[idx] = e.nativeEvent.layout.y;
            }}
          >
            <TranscriptLine
              startMs={seg.startMs}
              text={seg.text}
              translation={subtitleMode === 'EN+VI' ? seg.translation : undefined}
              active={idx === activeIndex}
              onPress={onSelectTime}
              onWordPress={onWordPress}
            />
          </View>
        ))}
      </ScrollView>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    backgroundColor: colors.surface,
    borderRadius: radii.card,
    borderWidth: borderWidths.thin,
    borderColor: colors.inkPrimary,
    padding: spacing.md,
    gap: spacing.sm,
  },
  heading: {
    color: colors.inkPrimary,
  },
  scroll: {
    maxHeight: 260,
  },
  scrollContent: {
    gap: spacing.xs,
  },
  hiddenBox: {
    backgroundColor: colors.subtle,
    borderRadius: radii.card,
    borderWidth: borderWidths.thin,
    borderColor: colors.borderSubtle,
    padding: spacing.md,
  },
});
