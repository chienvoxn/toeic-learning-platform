import React from 'react';
import { render } from '@testing-library/react-native';
import ProfileScreen from '../../app/(tabs)/profile';

jest.mock('expo-router', () => ({
  Link: jest.fn(({ children }: React.PropsWithChildren) => children),
}));

jest.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({ userEmail: 'learner@example.com', logout: jest.fn() }),
}));

const originalDev = __DEV__;

afterEach(() => {
  Object.assign(globalThis, { __DEV__: originalDev });
});

it('hides the design preview entry in production while keeping logout available', () => {
  Object.assign(globalThis, { __DEV__: false });
  const { queryByText, getByTestId } = render(<ProfileScreen />);
  expect(queryByText('Design System Preview')).toBeNull();
  expect(getByTestId('logout-button')).toBeTruthy();
});

it('keeps the design preview entry in development', () => {
  Object.assign(globalThis, { __DEV__: true });
  const { getByText } = render(<ProfileScreen />);
  expect(getByText('Design System Preview')).toBeTruthy();
});
