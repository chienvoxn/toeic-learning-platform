import React from 'react';
import { StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { Link } from 'expo-router';
import { Avatar, Button, Text } from '@/components/atoms';
import { useAuth } from '@/features/auth/AuthContext';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export default function ProfileScreen() {
  const { userEmail, logout } = useAuth();
  const displayName = userEmail ?? 'Học viên TOEIC';

  return (
    <SafeAreaView style={styles.safeArea}>
      <View style={styles.container}>
        <Text variant="h1">Hồ sơ</Text>
        <View style={[styles.card, shadows.brutal]}>
          <View style={styles.row}>
            <Avatar initials={displayName.slice(0, 2)} size="lg" />
            <View style={styles.info}>
              <Text variant="h3">{displayName}</Text>
              <Text variant="caption" tone="muted">
                Tài khoản TOEIC Play
              </Text>
            </View>
          </View>

          {__DEV__ && (
            <Link href="/preview" asChild>
              <Button
                label="Design System Preview"
                variant="secondary"
                onPress={() => {}}
              />
            </Link>
          )}

          <Button
            label="Đăng xuất"
            variant="destructive"
            onPress={() => void logout()}
            testID="logout-button"
          />
        </View>
      </View>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: colors.background,
  },
  container: {
    flex: 1,
    padding: spacing.lg,
    gap: spacing.lg,
  },
  card: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xl,
    padding: spacing.lg,
    gap: spacing.md,
  },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.md,
  },
  info: {
    flex: 1,
    gap: spacing.xs,
  },
});
