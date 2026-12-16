import React, { useEffect } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Stack, useRouter, useSegments } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { AuthProvider, useAuth } from '@/features/auth/AuthContext';
import { Spinner } from '@/components/atoms';
import { colors } from '@/theme';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 30_000,
    },
  },
});

function RootNavigator() {
  const { isAuthenticated, isHydrating } = useAuth();
  const segments = useSegments();
  const router = useRouter();

  useEffect(() => {
    if (isHydrating) return;
    const inLogin = segments[0] === 'login';
    const inPreview = segments[0] === 'preview';

    if (!isAuthenticated && !inLogin && !inPreview) {
      router.replace('/login');
    } else if (isAuthenticated && inLogin) {
      router.replace('/(tabs)');
    }
  }, [isAuthenticated, isHydrating, segments, router]);

  if (isHydrating) {
    return <Spinner label="Đang khởi tạo phiên..." />;
  }

  return (
    <Stack
      screenOptions={{
        headerStyle: { backgroundColor: colors.background },
        headerTintColor: colors.foreground,
        contentStyle: { backgroundColor: colors.background },
      }}
    >
      <Stack.Screen name="(tabs)" options={{ headerShown: false }} />
      <Stack.Screen name="login" options={{ title: 'Đăng nhập', headerShown: false }} />
      <Stack.Screen name="preview" options={{ title: 'Design System Preview' }} />
      <Stack.Screen name="study/[deckId]" options={{ title: 'Học từ' }} />
      <Stack.Screen name="vocabulary/[deckId]" options={{ title: 'Bộ từ' }} />
      <Stack.Screen name="listening/[lessonId]" options={{ title: 'Luyện nghe' }} />
    </Stack>
  );
}

export default function RootLayout() {
  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <StatusBar style="dark" />
        <RootNavigator />
      </AuthProvider>
    </QueryClientProvider>
  );
}
