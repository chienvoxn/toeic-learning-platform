import React, { useRef } from 'react';
import {
  Animated,
  Easing,
  Platform,
  Pressable,
  StyleProp,
  StyleSheet,
  View,
  ViewStyle,
} from 'react-native';
import { colors, motion, radii } from '@/theme';
import { useReduceMotion } from '@/lib/reduceMotion';

export interface HardShadowProps {
  children: React.ReactNode;
  offset?: number;
  shadowColor?: string;
  borderRadius?: number;
  style?: StyleProp<ViewStyle>;
  testID?: string;
}

/**
 * Cross-platform Neo-Brutalism hard offset shadow (no blur).
 * Uses native shadowOffset on iOS/Web and an absolute backing View on Android.
 */
export function HardShadow({
  children,
  offset = 3,
  shadowColor = colors.inkPrimary,
  borderRadius = radii.card,
  style,
  testID,
}: HardShadowProps) {
  if (Platform.OS === 'android') {
    return (
      <View style={[styles.androidWrapper, style]} testID={testID}>
        <View
          pointerEvents="none"
          style={[
            styles.androidShadow,
            {
              backgroundColor: shadowColor,
              borderRadius,
              top: offset,
              left: offset,
              right: -offset,
              bottom: -offset,
            },
          ]}
        />
        {children}
      </View>
    );
  }

  return (
    <View
      testID={testID}
      style={[
        {
          shadowColor,
          shadowOffset: { width: offset, height: offset },
          shadowOpacity: 1,
          shadowRadius: 0,
        },
        style,
      ]}
    >
      {children}
    </View>
  );
}

export interface PressableBrutalProps {
  children: React.ReactNode;
  onPress?: () => void;
  disabled?: boolean;
  offset?: number;
  shadowColor?: string;
  borderRadius?: number;
  style?: StyleProp<ViewStyle>;
  contentStyle?: StyleProp<ViewStyle>;
  accessibilityLabel?: string;
  accessibilityRole?: 'button' | 'link' | 'none';
  accessibilityState?: { disabled?: boolean; selected?: boolean; busy?: boolean };
  testID?: string;
}

/**
 * Tactile Neo-Brutalism pressable with hard offset shadow.
 * On press, translates by (offset, offset) and collapses shadow to 0 in 100ms ease-out.
 * Respects system reduce-motion preference.
 */
export function PressableBrutal({
  children,
  onPress,
  disabled = false,
  offset = 3,
  shadowColor = colors.inkPrimary,
  borderRadius = radii.button,
  style,
  contentStyle,
  accessibilityLabel,
  accessibilityRole = 'button',
  accessibilityState,
  testID,
}: PressableBrutalProps) {
  const reducedMotion = useReduceMotion();
  const translate = useRef(new Animated.Value(0)).current;

  const animateTo = (toValue: number) => {
    if (reducedMotion) {
      translate.setValue(toValue);
      return;
    }
    Animated.timing(translate, {
      toValue,
      duration: motion.pressMs,
      easing: Easing.out(Easing.ease),
      useNativeDriver: true,
    }).start();
  };

  const handlePressIn = () => {
    if (!disabled) {
      animateTo(offset);
    }
  };

  const handlePressOut = () => {
    animateTo(0);
  };

  return (
    <View style={[styles.pressableWrapper, style]}>
      <View
        pointerEvents="none"
        style={[
          styles.backingShadow,
          {
            backgroundColor: disabled ? colors.borderSubtle : shadowColor,
            borderRadius,
            top: offset,
            left: offset,
            right: -offset,
            bottom: -offset,
          },
        ]}
      />
      <Animated.View
        style={{
          transform: [{ translateX: translate }, { translateY: translate }],
        }}
      >
        <Pressable
          testID={testID}
          onPress={onPress}
          onPressIn={handlePressIn}
          onPressOut={handlePressOut}
          disabled={disabled}
          accessibilityRole={accessibilityRole}
          accessibilityLabel={accessibilityLabel}
          accessibilityState={{ disabled, ...accessibilityState }}
          style={contentStyle}
        >
          {children}
        </Pressable>
      </Animated.View>
    </View>
  );
}

const styles = StyleSheet.create({
  androidWrapper: {
    position: 'relative',
  },
  androidShadow: {
    position: 'absolute',
  },
  pressableWrapper: {
    position: 'relative',
  },
  backingShadow: {
    position: 'absolute',
  },
});
