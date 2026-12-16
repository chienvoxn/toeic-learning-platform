import React from 'react';
import { View, StyleSheet, ViewStyle, StyleProp } from 'react-native';
import { colors, radii, borderWidths } from '@/theme';

export interface LipSurfaceProps {
  children: React.ReactNode;
  fillColor?: string;
  borderColor?: string;
  lipColor?: string;
  radius?: number;
  style?: StyleProp<ViewStyle>;
  testID?: string;
}

/**
 * DS2 Tactile 3D Surface: 2px border + 4px bottom lip, zero blurry shadows.
 */
export function LipSurface({
  children,
  fillColor = colors.surface,
  borderColor = colors.borderNeutral,
  lipColor = colors.borderLipNeutral,
  radius = radii.card,
  style,
  testID,
}: LipSurfaceProps) {
  return (
    <View
      testID={testID}
      style={[
        styles.surface,
        {
          backgroundColor: fillColor,
          borderColor,
          borderBottomColor: lipColor,
          borderRadius: radius,
        },
        style,
      ]}
    >
      {children}
    </View>
  );
}

const styles = StyleSheet.create({
  surface: {
    borderWidth: borderWidths.base,
    borderBottomWidth: borderWidths.lip,
    overflow: 'hidden',
  },
});
