import React, { useState } from 'react';
import { KeyboardAvoidingView, Platform, Pressable, ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { Button, Icon, LipSurface, Text, TextInput } from '@/components/atoms';
import { ApiClientError } from '@/api';
import { useAuth } from '@/features/auth/AuthContext';
import { borderWidths, colors, radii, spacing, typography } from '@/theme';

type AuthMode = 'login' | 'register';

function mapAuthError(err: unknown, mode: AuthMode): string {
  if (err instanceof ApiClientError) {
    if (err.status === 409) {
      return 'Email này đã được sử dụng. Vui lòng đăng nhập hoặc dùng email khác.';
    }
    if (err.status === 401) {
      return 'Email hoặc mật khẩu chưa đúng.';
    }
    if (err.status === 429) {
      return 'Bạn thao tác quá nhanh. Vui lòng thử lại sau ít phút.';
    }
    if (err.status === 0) {
      return 'Không thể kết nối máy chủ. Vui lòng kiểm tra mạng.';
    }
    return err.message;
  }
  return mode === 'login'
    ? 'Đăng nhập thất bại. Vui lòng thử lại.'
    : 'Đăng ký thất bại. Vui lòng thử lại.';
}

export default function LoginScreen() {
  const { login, register } = useAuth();
  const [mode, setMode] = useState<AuthMode>('login');
  const [email, setEmail] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);

  const [emailError, setEmailError] = useState<string | undefined>(undefined);
  const [displayNameError, setDisplayNameError] = useState<string | undefined>(undefined);
  const [passwordError, setPasswordError] = useState<string | undefined>(undefined);
  const [confirmPasswordError, setConfirmPasswordError] = useState<string | undefined>(undefined);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const switchMode = (nextMode: AuthMode) => {
    setMode(nextMode);
    setEmailError(undefined);
    setDisplayNameError(undefined);
    setPasswordError(undefined);
    setConfirmPasswordError(undefined);
    setErrorMessage(null);
  };

  const handleSubmit = async () => {
    const trimmedEmail = email.trim();
    const trimmedName = displayName.trim();
    let hasFieldError = false;

    if (!trimmedEmail || !trimmedEmail.includes('@')) {
      setEmailError('Vui lòng nhập email hợp lệ.');
      hasFieldError = true;
    } else {
      setEmailError(undefined);
    }

    if (mode === 'register') {
      if (trimmedName.length < 2 || trimmedName.length > 120) {
        setDisplayNameError('Tên hiển thị từ 2 đến 120 ký tự.');
        hasFieldError = true;
      } else {
        setDisplayNameError(undefined);
      }

      if (password.length < 8 || password.length > 72) {
        setPasswordError('Mật khẩu từ 8 đến 72 ký tự.');
        hasFieldError = true;
      } else {
        setPasswordError(undefined);
      }

      if (confirmPassword !== password) {
        setConfirmPasswordError('Mật khẩu xác nhận không khớp.');
        hasFieldError = true;
      } else {
        setConfirmPasswordError(undefined);
      }
    } else {
      if (!password) {
        setPasswordError('Vui lòng nhập mật khẩu.');
        hasFieldError = true;
      } else {
        setPasswordError(undefined);
      }
    }

    if (hasFieldError) {
      setErrorMessage(null);
      return;
    }

    setErrorMessage(null);
    setSubmitting(true);
    try {
      if (mode === 'login') {
        await login(trimmedEmail, password);
      } else {
        await register(trimmedEmail, trimmedName, password);
      }
    } catch (err) {
      setErrorMessage(mapAuthError(err, mode));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <SafeAreaView style={styles.safeArea}>
      <KeyboardAvoidingView
        style={styles.flex}
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
      >
        <ScrollView
          contentContainerStyle={styles.scrollContent}
          keyboardShouldPersistTaps="handled"
        >
          <View style={styles.container}>
            <View style={styles.emblemWrap}>
              <LipSurface
                fillColor={colors.brandPrimary}
                borderColor={colors.brandPrimaryLip}
                lipColor={colors.brandPrimaryLip}
                radius={radii.button}
                style={styles.emblem}
                testID="auth-emblem"
              >
                <Icon name="school" size={32} color={colors.primaryForeground} />
              </LipSurface>
              <Text variant="display" style={styles.title}>
                {mode === 'login' ? 'Chào mừng trở lại!' : 'Tạo tài khoản'}
              </Text>
              <Text variant="body" tone="muted" style={styles.subtitle}>
                {mode === 'login'
                  ? 'Tiếp tục luyện từ vựng và nghe hiểu mỗi ngày.'
                  : 'Bắt đầu hành trình chinh phục TOEIC cùng bạn.'}
              </Text>
            </View>

            <View style={styles.modeToggle} accessibilityRole="tablist">
              <Pressable
                accessibilityRole="tab"
                accessibilityState={{ selected: mode === 'login' }}
                onPress={() => switchMode('login')}
                style={[styles.modePill, mode === 'login' && styles.modePillActive]}
                testID="auth-mode-login"
              >
                <Text
                  variant="label"
                  style={[styles.modeText, mode === 'login' && styles.modeTextActive]}
                >
                  Đăng nhập
                </Text>
              </Pressable>
              <Pressable
                accessibilityRole="tab"
                accessibilityState={{ selected: mode === 'register' }}
                onPress={() => switchMode('register')}
                style={[styles.modePill, mode === 'register' && styles.modePillActive]}
                testID="auth-mode-register"
              >
                <Text
                  variant="label"
                  style={[styles.modeText, mode === 'register' && styles.modeTextActive]}
                >
                  Đăng ký
                </Text>
              </Pressable>
            </View>

            <LipSurface style={styles.card}>
              {mode === 'register' ? (
                <TextInput
                  label="Tên hiển thị"
                  value={displayName}
                  onChangeText={(text) => {
                    setDisplayName(text);
                    if (displayNameError) setDisplayNameError(undefined);
                  }}
                  placeholder="Nguyễn Văn A"
                  error={displayNameError}
                  testID="register-name-input"
                />
              ) : null}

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
                  accessibilityRole="button"
                  accessibilityLabel={showPassword ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
                  onPress={() => setShowPassword((prev) => !prev)}
                  style={styles.eyeButton}
                  testID="toggle-password-visibility"
                >
                  <Icon
                    name={showPassword ? 'eye-off' : 'eye'}
                    size={20}
                    color={colors.inkSecondary}
                  />
                </Pressable>
              </View>

              {mode === 'register' ? (
                <TextInput
                  label="Xác nhận mật khẩu"
                  value={confirmPassword}
                  onChangeText={(text) => {
                    setConfirmPassword(text);
                    if (confirmPasswordError) setConfirmPasswordError(undefined);
                  }}
                  secureTextEntry={!showPassword}
                  placeholder="••••••••"
                  error={confirmPasswordError}
                  testID="register-confirm-password-input"
                />
              ) : null}

              {errorMessage ? (
                <View style={styles.errorBanner} accessibilityRole="alert" testID="auth-error-banner">
                  <Text variant="caption" style={styles.errorBannerText}>
                    {errorMessage}
                  </Text>
                </View>
              ) : null}

              <Button
                label={mode === 'login' ? 'ĐĂNG NHẬP' : 'TẠO TÀI KHOẢN'}
                onPress={() => void handleSubmit()}
                loading={submitting}
                testID="login-submit-button"
              />
            </LipSurface>
          </View>
        </ScrollView>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  flex: {
    flex: 1,
  },
  safeArea: {
    flex: 1,
    backgroundColor: colors.canvas,
  },
  scrollContent: {
    flexGrow: 1,
    justifyContent: 'center',
    paddingHorizontal: spacing.screenPaddingHorizontal,
    paddingVertical: spacing.xxl,
  },
  container: {
    width: '100%',
    maxWidth: 420,
    alignSelf: 'center',
    gap: spacing.lg,
  },
  emblemWrap: {
    alignItems: 'center',
    gap: spacing.sm,
  },
  emblem: {
    width: 64,
    height: 64,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: {
    textAlign: 'center',
    marginTop: spacing.xs,
  },
  subtitle: {
    textAlign: 'center',
  },
  modeToggle: {
    flexDirection: 'row',
    backgroundColor: colors.subtle,
    borderRadius: radii.pill,
    padding: spacing.xs,
    borderWidth: borderWidths.base,
    borderColor: colors.borderNeutral,
  },
  modePill: {
    flex: 1,
    minHeight: 44,
    borderRadius: radii.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  modePillActive: {
    backgroundColor: colors.surface,
  },
  modeText: {
    fontFamily: typography.fontFamily.heading,
    color: colors.inkSecondary,
  },
  modeTextActive: {
    color: colors.brandSecondary,
  },
  card: {
    padding: spacing.xl,
    gap: spacing.lg,
  },
  passwordGroup: {
    position: 'relative',
  },
  passwordInput: {
    paddingRight: 48,
  },
  eyeButton: {
    position: 'absolute',
    right: spacing.sm,
    top: 26,
    width: 44,
    height: 44,
    alignItems: 'center',
    justifyContent: 'center',
  },
  errorBanner: {
    backgroundColor: colors.accentDangerTint,
    borderRadius: radii.button,
    borderWidth: borderWidths.base,
    borderColor: colors.accentDanger,
    padding: spacing.md,
  },
  errorBannerText: {
    color: colors.accentDangerLip,
  },
});
