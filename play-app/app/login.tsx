import React, { useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { Link } from 'expo-router';
import { Button, Text, TextInput } from '@/components/atoms';
import { ApiClientError } from '@/api';
import { useAuth } from '@/features/auth/AuthContext';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export default function LoginScreen() {
  const { login } = useAuth();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const handleLogin = async () => {
    if (!email.trim() || !password) {
      setErrorMessage('Vui lòng nhập đầy đủ email và mật khẩu.');
      return;
    }

    setErrorMessage(null);
    setSubmitting(true);
    try {
      await login(email.trim(), password);
    } catch (err) {
      if (err instanceof ApiClientError) {
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Đăng nhập thất bại. Vui lòng thử lại.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <SafeAreaView style={styles.safeArea}>
      <View style={styles.container}>
        <View style={[styles.card, shadows.brutalLg]}>
          <View style={styles.header}>
            <Text variant="h1">TOEIC Play</Text>
            <Text variant="body" tone="muted">
              Đăng nhập để tiếp tục luyện tập mỗi ngày
            </Text>
          </View>

          <TextInput
            label="Email"
            value={email}
            onChangeText={setEmail}
            autoCapitalize="none"
            keyboardType="email-address"
            placeholder="learner@example.com"
            testID="login-email-input"
          />

          <TextInput
            label="Mật khẩu"
            value={password}
            onChangeText={setPassword}
            secureTextEntry
            placeholder="••••••••"
            testID="login-password-input"
          />

          {errorMessage ? (
            <View style={styles.errorBox} accessibilityRole="alert">
              <Text variant="caption">{errorMessage}</Text>
            </View>
          ) : null}

          <Button
            label="Đăng nhập"
            onPress={handleLogin}
            loading={submitting}
            testID="login-submit-button"
          />

          <Link href="/preview" asChild>
            <Button
              label="Xem Design System Preview"
              variant="outline"
              onPress={() => {}}
            />
          </Link>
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
    justifyContent: 'center',
    alignItems: 'center',
    padding: spacing.lg,
  },
  card: {
    width: '100%',
    maxWidth: 420,
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xl,
    padding: spacing.xl,
    gap: spacing.lg,
  },
  header: {
    gap: spacing.xs,
  },
  errorBox: {
    backgroundColor: colors.destructive,
    borderWidth: borderWidths.thin,
    borderColor: colors.border,
    borderRadius: radii.md,
    padding: spacing.sm,
  },
});
