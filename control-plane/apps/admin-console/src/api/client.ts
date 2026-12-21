import createClient, { type Middleware } from "openapi-fetch";

import type { components, paths } from "./schema";

/** The signed-in caller as `GET /api/v1/me` returns it (spec 010 plan D6). */
export type Me = components["schemas"]["Me"];

/** Where the browser goes to sign in again, back to the page it was on. */
export function signInUrl(location: Pick<Location, "pathname" | "search">): string {
  return `/auth/login?returnTo=${encodeURIComponent(location.pathname + location.search)}`;
}

/** Sends the browser to sign-in on a 401 from the BFF (session missing or expired) (TS-010-44). */
export function signInOn401(navigate: (url: string) => void, location: () => Pick<Location, "pathname" | "search">): Middleware {
  return {
    onResponse({ response }) {
      if (response.status === 401) {
        navigate(signInUrl(location()));
      }
      return response;
    },
  };
}

/**
 * The only way the console calls the control-plane API (spec 010 plan D2, AC-010-2): typed from openapi.yaml, so a
 * path, parameter or field the API does not document fails the type check. Requests go to the console's own origin
 * (the BFF), which adds the operator's token; the browser never holds a token.
 */
export const api = createClient<paths>({
  // The page's own origin; fetch looked up per call (tests substitute it).
  baseUrl: typeof window === "undefined" ? "" : window.location.origin,
  credentials: "same-origin",
  headers: { Accept: "application/json" },
  fetch: (request: Request) => globalThis.fetch(request),
});

api.use(signInOn401((url) => window.location.assign(url), () => window.location));
