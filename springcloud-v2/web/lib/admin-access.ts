"use client";

import { useEffect, useState } from "react";
import { get } from "./api";

export interface AdminAccess {
  superAdmin: boolean;
  permissions: string[];
  roles: string[];
}

type AccessResult = { token: string; access: AdminAccess | null; error: string };

/** Server access is checked on entry, and again when switching back to this window. */
export function useAdminAccess(token: string | null) {
  const [result, setResult] = useState<AccessResult>();
  const [revision, refresh] = useState(0);
  useEffect(() => {
    if (!token) return;
    let active = true;
    let request = 0;
    const load = () => {
      const id = ++request;
      get<AdminAccess>("/admin/rbac/me").then((access) => {
        if (active && request === id) setResult({ token, access, error: "" });
      }).catch((error: Error) => {
        if (active && request === id) setResult({ token, access: null, error: error.message });
      });
    };
    load();
    window.addEventListener("focus", load);
    return () => { active = false; window.removeEventListener("focus", load); };
  }, [token, revision]);

  const current = result?.token === token ? result : undefined;
  return { access: current?.access ?? null, error: current?.error ?? "", loading: !!token && !current,
    reload: () => { setResult(undefined); refresh((value) => value + 1); } };
}
