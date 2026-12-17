import React from 'react';
import { Modal, Pressable, StyleSheet, View } from 'react-native';
import { IconButton } from '@/components/atoms';
import {
  WordLookupSheetBody,
  WordLookupSheetBodyProps,
} from '@/components/molecules';
import { borderWidths, colors, radii, spacing } from '@/theme';

export interface WordLookupSheetProps extends WordLookupSheetBodyProps {
  visible: boolean;
  onClose: () => void;
}

export function WordLookupSheet({
  visible,
  onClose,
  reduceMotion = false,
  ...bodyProps
}: WordLookupSheetProps) {
  return (
    <Modal
      visible={visible}
      transparent
      animationType={reduceMotion ? 'none' : 'slide'}
      onRequestClose={onClose}
    >
      <View style={styles.overlay}>
        <Pressable
          style={styles.backdrop}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Đóng nền tra từ"
        />
        <View style={styles.sheet}>
          <View style={styles.headerRow}>
            <View style={styles.grabHandle} />
            <IconButton
              name="close"
              onPress={onClose}
              accessibilityLabel="Đóng bảng tra từ"
              size={20}
            />
          </View>
          <WordLookupSheetBody reduceMotion={reduceMotion} {...bodyProps} />
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  overlay: {
    flex: 1,
    justifyContent: 'flex-end',
  },
  backdrop: {
    ...StyleSheet.absoluteFillObject,
    backgroundColor: colors.backdrop,
  },
  sheet: {
    backgroundColor: colors.surface,
    borderTopLeftRadius: radii.xl + spacing.xs,
    borderTopRightRadius: radii.xl + spacing.xs,
    borderTopWidth: borderWidths.base,
    borderColor: colors.inkPrimary,
    paddingHorizontal: spacing.lg,
    paddingTop: spacing.sm,
    paddingBottom: spacing.xl,
    maxWidth: 640,
    width: '100%',
    alignSelf: 'center',
  },
  headerRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: spacing.sm,
  },
  grabHandle: {
    width: 40,
    height: 4,
    borderRadius: radii.pill,
    backgroundColor: colors.borderLipNeutral,
    marginLeft: 'auto',
    marginRight: 'auto',
  },
});
