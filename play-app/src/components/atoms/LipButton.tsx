import React, { useRef, useState } from 'react';
import {
  Animated,
  Easing,
  Pressable,
  StyleSheet,
  ViewStyle,
  StyleProp,
  AccessibilityRole,
} from 'react-native';
import { colors, radii, borderWidths, motion, spacing } from '@/theme';
import { useReduceMotion } from '@/lib/reduceMotion';

export interface LipButtonProps {
  children: React.ReactNode;
  onPress?: () => void;
  fillColor?: string;
  lipColor?: string;
  borderColor?: string;
  radius?: number;
  minHeight?: number;
  disabled?: boolean;
  accessibilityLabel?: string;
  accessibilityHint?: string;
  accessibilityRole?: AccessibilityRole;
  style?: StyleProp<ViewStyle>;
  testID?: string;
}

/**
 * DS2 3D Push-Button with 4px bottom lip.
 * Pressing animates translateY(+2px) over 80ms ease-out and reduces bottom lip to 2px.
 * Respects OS Reduce Motion setting.
 */
export function LipButton({
  children,
  onPress,
  fillColor = colors.brandPrimary,
  lipColor = colors.brandPrimaryLip,
  borderColor = lipColor,
  radius = radii.button,
  minHeight = 52,
  disabled = false,
  accessibilityLabel,
  accessibilityHint,
  accessibilityRole = 'button',
  style,
  testID,
}: LipButtonProps) {
  const reduceMotion = useReduceMotion();
  const [pressed, setPressed] = useState(false);
  const translateY = useRef(new Animated.Value(0)).current;

  const handlePressIn = () => {
    if (disabled) return;
    setPressed(true);
    if (reduceMotion) {
      translateY.setValue(2);
    } else {
      Animated.timing(translateY, {
        toValue: 2,
        duration: motion.pressMs,
        easing: Easing.out(Easing.ease),
        useNativeDriver: true,
      }).start();
    }
  };

  const handlePressOut = () => {
    setPressed(false);
    if (reduceMotion) {
      translateY.setValue(0);
    } else {
      Animated.timing(translateY, {
        toValue: 0,
        duration: motion.pressMs,
        easing: Easing.out(Easing.ease),
        useNativeDriver: true,
      }).start();
    }
  };

  return (
    <Pressable
      testID={testID}
      onPress={disabled ? undefined : onPress}
      onPressIn={handlePressIn}
      onPressOut={handlePressOut}
      disabled={disabled}
      accessibilityRole={accessibilityRole}
      accessibilityLabel={accessibilityLabel}
      accessibilityHint={accessibilityHint}
      accessibilityState={{ disabled }}
      style={styles.wrapper}
    >
      <Animated.View
        style={[
          styles.face,
          {
            minHeight: Math.max(minHeight, spacing.huge),
            backgroundColor: disabled ? colors.subtle : fillColor,
            borderColor: disabled ? colors.borderNeutral : borderColor,
            borderBottomColor: disabled ? colors.borderLipNeutral : lipColor,
            borderBottomWidth: pressed && !disabled ? borderWidths.lipPressed : borderWidths.lip,
            marginTop: pressed && !disabled ? borderWidths.lip - borderWidths.lipPressed : 0,
            borderRadius: radius,
            opacity: disabled ? 0.65 : 1,
          },
          style,
        ]}
      >
        {children}
      </Animated.View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  wrapper: {
    borderRadius: radii.button,
  },
  focused: {
    outlineWidth: 2,
    outlineColor: colors.ring,
  } as ViewStyle,
  face: {
    borderWidth: borderWidths.base,
    alignItems: 'center',
    justifyContent: 'center',
  },
});
