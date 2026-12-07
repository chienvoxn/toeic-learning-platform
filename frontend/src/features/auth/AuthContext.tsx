import React, { createContext, useContext, useState, useEffect, useCallback, useRef } from 'react';
import { UserView, Session, RbacAccess } from '@/types/auth';
import { getAuthToken, setAuthToken, apiRequest } from '@/lib/api-client';
import { clearPrivateQueryCache } from '@/lib/query-client';
import { clearProtectedMediaCache } from '@/lib/protected-media';
import { playbackRegistry } from '@/features/listening/playbackSession';

const PLAYBACK_STOP_BOUND_MS = 2000;

async function stopActivePlaybackBounded(): Promise<void> {
  if (!playbackRegistry.hasActive()) {
    return;
  }
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    await Promise.race([
      playbackRegistry.stopAll(),
      new Promise<void>((resolve) => {
        timer = setTimeout(resolve, PLAYBACK_STOP_BOUND_MS);
      }),
    ]);
  } catch {
    // Best-effort cleanup before clearing credentials
  } finally {
    if (timer !== undefined) {
      clearTimeout(timer);
    }
  }
}

interface AuthContextType {
  user: UserView | null;
  roles: string[];
  permissions: string[];
  isAuthenticated: boolean;
  isLoading: boolean;
  login: (session: Session) => Promise<void>;
  logout: () => void | Promise<void>;
  hasRole: (role: string) => boolean;
  hasPermission: (permission: string) => boolean;
  refreshRbac: () => Promise<void>;
}

const AuthContext = createContext<AuthContextType | undefined>(undefined);

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<UserView | null>(null);
  const [roles, setRoles] = useState<string[]>([]);
  const [permissions, setPermissions] = useState<string[]>([]);
  const [isLoading, setIsLoading] = useState(true);

  const authReqSeqRef = useRef<number>(0);
  const isMountedRef = useRef<boolean>(true);

  useEffect(() => {
    isMountedRef.current = true;
    return () => {
      isMountedRef.current = false;
      authReqSeqRef.current += 1;
    };
  }, []);

  const fetchRbacAndProfile = useCallback(async () => {
    const currentSeq = ++authReqSeqRef.current;
    const currentToken = getAuthToken();
    try {
      const [userProfile, rbac] = await Promise.all([
        apiRequest<UserView>('/ms/v1/identity/me'),
        apiRequest<RbacAccess>('/ms/v1/identity/rbac/me'),
      ]);
      if (!isMountedRef.current || currentSeq !== authReqSeqRef.current || currentToken !== getAuthToken()) {
        return;
      }
      setUser(userProfile);
      setRoles(rbac.roles || []);
      setPermissions(rbac.permissions || []);
    } catch (error) {
      if (!isMountedRef.current || currentSeq !== authReqSeqRef.current || currentToken !== getAuthToken()) {
        return;
      }
      console.warn('Phiên đăng nhập không hợp lệ hoặc đã hết hạn:', error);
      setAuthToken(null);
      setUser(null);
      setRoles([]);
      setPermissions([]);
      clearPrivateQueryCache();
      clearProtectedMediaCache();
    } finally {
      if (isMountedRef.current && currentSeq === authReqSeqRef.current) {
        setIsLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    const token = getAuthToken();
    if (token) {
      fetchRbacAndProfile();
    } else {
      setIsLoading(false);
    }
  }, [fetchRbacAndProfile]);

  const login = async (session: Session) => {
    const seq = ++authReqSeqRef.current;
    const isSwitchingAccount =
      (user !== null && user.userId !== session.user.userId) ||
      (user === null && getAuthToken() !== null && getAuthToken() !== session.accessToken);
    if (isSwitchingAccount && playbackRegistry.hasActive()) {
      await stopActivePlaybackBounded();
      if (!isMountedRef.current || seq !== authReqSeqRef.current) {
        return;
      }
    }
    if (isSwitchingAccount) {
      clearPrivateQueryCache();
      clearProtectedMediaCache();
    }
    setAuthToken(session.accessToken);
    setUser(session.user);
    await fetchRbacAndProfile();
  };

  const logout = () => {
    const seq = ++authReqSeqRef.current;
    const clearSession = () => {
      if (seq !== authReqSeqRef.current) {
        return;
      }
      setAuthToken(null);
      setUser(null);
      setRoles([]);
      setPermissions([]);
      setIsLoading(false);
      clearPrivateQueryCache();
      clearProtectedMediaCache();
    };

    if (!playbackRegistry.hasActive()) {
      clearSession();
      return;
    }

    return stopActivePlaybackBounded().finally(clearSession);
  };

  const hasRole = (role: string): boolean => {
    if (!user) return false;
    if (user.role === role) return true;
    return roles.includes(role);
  };

  const hasPermission = (permission: string): boolean => {
    return permissions.includes(permission);
  };

  const refreshRbac = async () => {
    if (getAuthToken()) {
      await fetchRbacAndProfile();
    }
  };

  return (
    <AuthContext.Provider
      value={{
        user,
        roles,
        permissions,
        isAuthenticated: !!user,
        isLoading,
        login,
        logout,
        hasRole,
        hasPermission,
        refreshRbac,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextType {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
}

export function useOptionalAuthUserKey(): string | null {
  const context = useContext(AuthContext);
  return context?.user?.userId ?? null;
}
