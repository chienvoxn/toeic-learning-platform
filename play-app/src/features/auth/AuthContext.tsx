import React, {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useState,
} from 'react';
import { useQueryClient } from '@tanstack/react-query';
import {
  getStoredToken,
  loginWithPassword,
  registerWithPassword,
  setStoredToken,
  setUnauthorizedHandler,
} from '@/api';

interface AuthContextValue {
  isAuthenticated: boolean;
  isHydrating: boolean;
  userEmail: string | null;
  login: (email: string, password: string) => Promise<void>;
  register: (email: string, displayName: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const queryClient = useQueryClient();
  const [isAuthenticated, setIsAuthenticated] = useState(false);
  const [isHydrating, setIsHydrating] = useState(true);
  const [userEmail, setUserEmail] = useState<string | null>(null);

  const logout = useCallback(async () => {
    await setStoredToken(null);
    queryClient.clear();
    setUserEmail(null);
    setIsAuthenticated(false);
  }, [queryClient]);

  useEffect(() => {
    let mounted = true;
    getStoredToken()
      .then((token) => {
        if (mounted) {
          setIsAuthenticated(Boolean(token));
          setIsHydrating(false);
        }
      })
      .catch(() => {
        if (mounted) {
          setIsAuthenticated(false);
          setIsHydrating(false);
        }
      });

    return () => {
      mounted = false;
    };
  }, []);

  useEffect(() => {
    setUnauthorizedHandler(() => {
      void logout();
    });
    return () => {
      setUnauthorizedHandler(null);
    };
  }, [logout]);

  const login = useCallback(async (email: string, password: string) => {
    const response = await loginWithPassword({ email, password });
    await setStoredToken(response.accessToken);
    setUserEmail(response.user?.email ?? email);
    setIsAuthenticated(true);
  }, []);

  const register = useCallback(
    async (email: string, displayName: string, password: string) => {
      const response = await registerWithPassword({ email, displayName, password });
      if (response?.accessToken) {
        await setStoredToken(response.accessToken);
        setUserEmail(response.user?.email ?? email);
        setIsAuthenticated(true);
      } else {
        await login(email, password);
      }
    },
    [login],
  );

  return (
    <AuthContext.Provider
      value={{
        isAuthenticated,
        isHydrating,
        userEmail,
        login,
        register,
        logout,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return ctx;
}
