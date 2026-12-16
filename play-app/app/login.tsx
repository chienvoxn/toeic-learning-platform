import React, { useState } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { Button, HardShadow, Icon, Text, TextInput } from '@/components/atoms';
import { ApiClientError } from '@/api';
import { useAuth } from '@/features/auth/AuthContext';
import { borderWidths, colors, radii, spacing } from '@/theme';

export default function LoginScreen() {
  const { login } = useAuth();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [emailError, setEmailError] = useState<string | undefined>(undefined);
  const [passwordError, setPasswordError] = useState<string | undefined>(undefined);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const handleLogin = async () => {
    const trimmedEmail = email.trim();
    let hasFieldError = false;

    if (!trimmedEmail) {
      setEmailError('Vui lòng nhập email.');
      hasFieldError = true;
    } else {
      setEmailError(undefined);
    }

    if (!password) {
      setPasswordError('Vui lòng nhập mật khẩu.');
      hasFieldError = true;
    } else {
      setPasswordError(undefined);
    }

    if (hasFieldError) {
      setErrorMessage(null);
      return;
    }

    setErrorMessage(null);
    setSubmitting(true);
    try {
      await login(trimmedEmail, password);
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
      <View style={styles.topBar}>
        <Text variant="h2" style={styles.wordmark}>
          TOEIC Play
        </Text>
      </View>

      <View style={styles.container}>
        <HardShadow offset={4} borderRadius={radii.card} style={styles.cardWrapper}>
          <View style={styles.card}>
            <View style={styles.header}>
              <Text variant="display">Đăng nhập</Text>
              <Text variant="body" tone="muted">
                Tiếp tục luyện tập từ vựng và nghe hiểu mỗi ngày.
              </Text>
            </View>

            <TextInput
              label="Email"
              value={email}
              onChangeText={(text) => {
                setEmail(text);
                if (emailError) setEmailError(undefined);
              }}
              autoCapitalize="none"
              keyboardType="email-address"
              placeholder="learner@example.com"
              error={emailError}
              testID="login-email-input"
            />

            <View style={styles.passwordGroup}>
              <TextInput
                label="Mật khẩu"
                value={password}
                onChangeText={(text) => {
                  setPassword(text);
                  if (passwordError) setPasswordError(undefined);
                }}
                secureTextEntry={!showPassword}
                placeholder="••••••••"
                error={passwordError}
                style={styles.passwordInput}
                testID="login-password-input"
              />
              <Pressable
                onPress={() => setShowPassword((prev) => !prev)}
                accessibilityRole="button"
                accessibilityLabel={showPassword ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
                testID="login-toggle-password"
                style={styles.eyeButton}
              >
                <Icon
                  name={showPassword ? 'eye-off-outline' : 'eye-outline'}
                  size={20}
                  color={colors.inkSecondary}
                />
              </Pressable>
            </View>

            {errorMessage ? (
              <Text variant="caption" tone="danger" accessibilityRole="alert" testID="login-error-text">
                {errorMessage}
              </Text>
            ) : null}

            <Button
              label="Đăng nhập"
              onPress={handleLogin}
              loading={submitting}
              testID="login-submit-button"
            />
          </View>
        </HardShadow>
      </View>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: colors.canvas,
  },
  topBar: {
    paddingHorizontal: spacing.screenPaddingHorizontal,
    paddingTop: spacing.lg,
  },
  wordmark: {
    color: colors.inkPrimary,
  },
  container: {
    flex: 1,
    justifyContent: 'center',
    alignItems: 'center',
    paddingHorizontal: spacing.screenPaddingHorizontal,
    paddingBottom: spacing.xxxl,
  },
  cardWrapper: {
    width: '100%',
    maxWidth: 420,
  },
  card: {
    width: '100%',
    backgroundColor: colors.surface,
    borderWidth: borderWidths.base,
    borderColor: colors.inkPrimary,
    borderRadius: radii.card,
    padding: spacing.xxl,
    gap: spacing.lg,
  },
  header: {
    gap: spacing.xs,
  },
  passwordGroup: {
    position: 'relative',
    width: '100%',
  },
  passwordInput: {
    paddingRight: spacing.huge,
  },
  eyeButton: {
    position: 'absolute',
    right: 2,
    top: 24,
    width: spacing.huge,
    height: spacing.huge,
    alignItems: 'center',
    justifyContent: 'center',
  },
});
