import React from 'react';
import { Tabs } from 'expo-router';
import { Icon } from '@/components/atoms';
import { borderWidths, colors } from '@/theme';

export default function TabsLayout() {
  return (
    <Tabs
      screenOptions={{
        headerShown: false,
        tabBarActiveTintColor: colors.brandPrimary,
        tabBarInactiveTintColor: colors.inkSecondary,
        tabBarStyle: {
          backgroundColor: colors.surface,
          borderTopColor: colors.borderNeutral,
          borderTopWidth: borderWidths.base,
        },
      }}
    >
      <Tabs.Screen
        name="index"
        options={{
          title: 'Trang chủ',
          tabBarIcon: ({ color, size }) => (
            <Icon name="home" size={size} color={color} />
          ),
        }}
      />
      <Tabs.Screen
        name="vocabulary"
        options={{
          title: 'Học từ',
          tabBarIcon: ({ color, size }) => (
            <Icon name="albums" size={size} color={color} />
          ),
        }}
      />
      <Tabs.Screen
        name="listening"
        options={{
          title: 'Luyện nghe',
          tabBarIcon: ({ color, size }) => (
            <Icon name="headset" size={size} color={color} />
          ),
        }}
      />
      <Tabs.Screen
        name="profile"
        options={{
          title: 'Hồ sơ',
          tabBarIcon: ({ color, size }) => (
            <Icon name="person" size={size} color={color} />
          ),
        }}
      />
    </Tabs>
  );
}
