import { useQuery } from "@tanstack/react-query";
import { createContext, useContext, type ReactNode } from "react";

import { api, type Me } from "../api/client";
import { unwrap } from "../api/problem";

// Who is signed in and what they may do (spec 010 plan D6, FR-010-6). The console only hides what the API would
// refuse anyway; every check stays in the API (spec 004).

const MeContext = createContext<Me | undefined>(undefined);

export function useMeQuery() {
  return useQuery({ queryKey: ["me"], queryFn: async () => unwrap(await api.GET("/api/v1/me")), staleTime: 60_000, retry: false });
}

export function MeProvider({ me, children }: { me: Me; children: ReactNode }) {
  return <MeContext.Provider value={me}>{children}</MeContext.Provider>;
}

export function useMe(): Me {
  const me = useContext(MeContext);
  if (me === undefined) {
    throw new Error("useMe outside MeProvider");
  }
  return me;
}

export function useCan(permission: string): boolean {
  return (useMe().permissions ?? []).includes(permission);
}

/** Renders its children only if the signed-in user has the permission. */
export function Can({ permission, children }: { permission: string; children: ReactNode }) {
  return useCan(permission) ? <>{children}</> : null;
}
