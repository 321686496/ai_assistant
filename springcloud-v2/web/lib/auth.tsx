"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { useRouter } from "next/navigation";
import { get, normalizeUser, onUnauthorized } from "./api";
import { clearSession, readSession, Session, User, writeSession } from "./session";

interface AuthContextValue {
  token: string | null;
  user: User | null;
  ready: boolean;
  setAuth: (token: string, user: User) => void;
  setUser: (user: User) => void;
  refreshUser: () => Promise<void>;
  logout: () => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const router = useRouter();
  const [session, setSession] = useState<Session | null>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    setSession(readSession());
    setReady(true);
  }, []);

  useEffect(
    () =>
      onUnauthorized(() => {
        setSession(null);
        router.replace("/login");
      }),
    [router],
  );

  const setAuth = useCallback((token: string, user: User) => {
    const next = { token, user };
    writeSession(next);
    setSession(next);
  }, []);

  const setUser = useCallback((user: User) => {
    setSession((prev) => {
      if (!prev) return prev;
      const next = { token: prev.token, user };
      writeSession(next);
      return next;
    });
  }, []);

  const logout = useCallback(() => {
    clearSession();
    setSession(null);
  }, []);

  const refreshUser = useCallback(async () => {
    const profile = await get<unknown>("/users/me");
    const user = normalizeUser(profile);
    setSession((prev) => {
      if (!prev) return prev;
      const next = { token: prev.token, user };
      writeSession(next);
      return next;
    });
  }, []);

  const token = session?.token ?? null;

  useEffect(() => {
    if (!token) return;
    let cancelled = false;
    get<unknown>("/users/me")
      .then((profile) => {
        if (cancelled) return;
        const user = normalizeUser(profile);
        setSession((prev) => {
          if (!prev) return prev;
          const next = { token: prev.token, user };
          writeSession(next);
          return next;
        });
      })
      .catch(() => {
        /* 401 已由全局处理器处理，其余错误保留本地缓存 */
      });
    return () => {
      cancelled = true;
    };
  }, [token]);

  const value = useMemo<AuthContextValue>(
    () => ({
      token,
      user: session?.user ?? null,
      ready,
      setAuth,
      setUser,
      refreshUser,
      logout,
    }),
    [token, session?.user, ready, setAuth, setUser, refreshUser, logout],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth 必须在 AuthProvider 内使用");
  return ctx;
}
