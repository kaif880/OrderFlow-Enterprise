import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { hasAllowedRole } from '../config/rbac';
import {
  changePasswordRequest,
  loginRequest,
  logoutAllRequest,
  logoutRequest,
  refreshSessionRequest,
} from '../services/authApi';
import { readBrowserCookie, registerAuthSessionBridge } from '../services/platformApi';
import type { RoleName, TokenSessionResponse, UserProfile } from '../types/auth';

interface AuthContextValue {
  user: UserProfile | null;
  accessToken: string | null;
  isAuthenticated: boolean;
  initializing: boolean;
  sessionNotice: string | null;
  clearSessionNotice: () => void;
  login: (email: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
  logoutAll: () => Promise<void>;
  changePassword: (currentPassword: string, newPassword: string) => Promise<void>;
  refreshSession: () => Promise<string | null>;
  hasAnyRole: (roles?: RoleName[]) => boolean;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<UserProfile | null>(null);
  const [accessToken, setAccessToken] = useState<string | null>(null);
  const [initializing, setInitializing] = useState<boolean>(true);
  const [sessionNotice, setSessionNotice] = useState<string | null>(null);

  // Keep in-memory token ref for synchronous access inside fetch bridge (never persisted to storage)
  const accessTokenRef = useRef<string | null>(null);
  const refreshPromiseRef = useRef<Promise<string | null> | null>(null);
  const refreshTimerRef = useRef<number | null>(null);

  const clearTimer = useCallback(() => {
    if (refreshTimerRef.current !== null) {
      window.clearTimeout(refreshTimerRef.current);
      refreshTimerRef.current = null;
    }
  }, []);

  const clearSessionState = useCallback(
    (notice?: string) => {
      clearTimer();
      accessTokenRef.current = null;
      setAccessToken(null);
      setUser(null);
      if (notice) {
        setSessionNotice(notice);
      }
    },
    [clearTimer]
  );

  const refreshSession = useCallback(async (): Promise<string | null> => {
    if (refreshPromiseRef.current) {
      return refreshPromiseRef.current;
    }
    const promise = (async () => {
      try {
        const res = await refreshSessionRequest();
        if (res.data) {
          accessTokenRef.current = res.data.accessToken;
          setAccessToken(res.data.accessToken);
          setUser(res.data.user);
          return res.data.accessToken;
        }
        return null;
      } catch {
        clearSessionState();
        return null;
      } finally {
        refreshPromiseRef.current = null;
      }
    })();

    refreshPromiseRef.current = promise;
    return promise;
  }, [clearSessionState]);

  const scheduleProactiveRefresh = useCallback(
    (expiresInSeconds: number) => {
      clearTimer();
      const refreshDelayMs = Math.max(15_000, (expiresInSeconds - 60) * 1000);
      refreshTimerRef.current = window.setTimeout(() => {
        void refreshSession();
      }, refreshDelayMs);
    },
    [clearTimer, refreshSession]
  );

  const applySession = useCallback(
    (session: TokenSessionResponse) => {
      accessTokenRef.current = session.accessToken;
      setAccessToken(session.accessToken);
      setUser(session.user);
      setSessionNotice(null);
      scheduleProactiveRefresh(session.expiresInSeconds);
    },
    [scheduleProactiveRefresh]
  );

  useEffect(() => {
    registerAuthSessionBridge({
      getAccessToken: () => accessTokenRef.current,
      refreshAccessToken: refreshSession,
      onSessionExpired: () => clearSessionState('Your session expired. Please sign in again.'),
    });
    return () => registerAuthSessionBridge(null);
  }, [clearSessionState, refreshSession]);

  useEffect(() => {
    let active = true;
    const bootstrap = async () => {
      // Only attempt silent refresh on mount when CSRF cookie indicates a potential active session
      if (readBrowserCookie('XSRF-TOKEN')) {
        const token = await refreshSession();
        if (active && token) {
          scheduleProactiveRefresh(900);
        }
      }
      if (active) {
        setInitializing(false);
      }
    };
    void bootstrap();
    return () => {
      active = false;
      clearTimer();
    };
  }, [clearTimer, refreshSession, scheduleProactiveRefresh]);

  const login = useCallback(
    async (email: string, password: string) => {
      const res = await loginRequest(email, password);
      if (res.data) {
        applySession(res.data);
      }
    },
    [applySession]
  );

  const logout = useCallback(async () => {
    try {
      await logoutRequest();
    } catch {
      // Clear local session state even if network/token already expired
    } finally {
      clearSessionState();
    }
  }, [clearSessionState]);

  const logoutAll = useCallback(async () => {
    try {
      await logoutAllRequest();
    } finally {
      clearSessionState('All active sessions were signed out.');
    }
  }, [clearSessionState]);

  const changePassword = useCallback(
    async (currentPassword: string, newPassword: string) => {
      await changePasswordRequest(currentPassword, newPassword);
      clearSessionState('Password updated. Please sign in with your new password.');
    },
    [clearSessionState]
  );

  const hasAnyRole = useCallback(
    (allowedRoles?: RoleName[]) => hasAllowedRole(user?.roles, allowedRoles),
    [user?.roles]
  );

  return (
    <AuthContext.Provider
      value={{
        user,
        accessToken,
        isAuthenticated: Boolean(user && accessToken),
        initializing,
        sessionNotice,
        clearSessionNotice: () => setSessionNotice(null),
        login,
        logout,
        logoutAll,
        changePassword,
        refreshSession,
        hasAnyRole,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

// eslint-disable-next-line react-refresh/only-export-components
export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return ctx;
}
