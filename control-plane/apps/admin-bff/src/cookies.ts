// Cookie names and flags (plan D4). "__Host-": Secure, Path=/, no Domain, so no other host can set or read them.

export const SESSION_COOKIE = "__Host-cp_session";
export const LOGIN_COOKIE = "__Host-cp_login";
/** Browsers keep about 4096 bytes per cookie including its name and flags; values are split above this. */
export const MAX_COOKIE_VALUE = 3800;
/** At most this many parts: tokens of any realistic size fit, a runaway value does not. */
export const MAX_PARTS = 3;

export function parseCookies(header: string | undefined): Map<string, string> {
  const cookies = new Map<string, string>();
  if (header === undefined) {
    return cookies;
  }
  for (const part of header.split(";")) {
    const eq = part.indexOf("=");
    if (eq > 0) {
      cookies.set(part.slice(0, eq).trim(), part.slice(eq + 1).trim());
    }
  }
  return cookies;
}

/**
 * @param sameSite Strict for the session (plan D4). The login cookie must be Lax: Keycloak sends the browser back to
 *                 /auth/callback from another site, and browsers send Strict cookies only on same-site navigations.
 */
export function setCookie(name: string, value: string, maxAgeSeconds: number, sameSite: "Strict" | "Lax" = "Strict"): string {
  return `${name}=${value}; Max-Age=${Math.max(0, Math.floor(maxAgeSeconds))}; Path=/; Secure; HttpOnly; SameSite=${sameSite}`;
}

export function clearCookie(name: string): string {
  return `${name}=; Max-Age=0; Path=/; Secure; HttpOnly; SameSite=Strict`;
}

/** A value as one or more cookies: `<name>` and, if needed, `<name>.1`, `<name>.2`. */
export function setSplitCookie(name: string, value: string, maxAgeSeconds: number): string[] {
  const parts: string[] = [];
  for (let i = 0; i < value.length; i += MAX_COOKIE_VALUE) {
    parts.push(value.slice(i, i + MAX_COOKIE_VALUE));
  }
  if (parts.length > MAX_PARTS) {
    throw new Error("Session too large for cookies");
  }
  const headers = parts.map((part, i) => setCookie(i === 0 ? name : `${name}.${i}`, part, maxAgeSeconds));
  for (let i = parts.length; i < MAX_PARTS; i++) {
    headers.push(clearCookie(`${name}.${i}`));
  }
  return headers;
}

export function readSplitCookie(cookies: Map<string, string>, name: string): string | undefined {
  const first = cookies.get(name);
  if (first === undefined) {
    return undefined;
  }
  let value = first;
  for (let i = 1; i < MAX_PARTS; i++) {
    const next = cookies.get(`${name}.${i}`);
    if (next === undefined) break;
    value += next;
  }
  return value;
}

export function clearSplitCookie(name: string): string[] {
  const headers = [clearCookie(name)];
  for (let i = 1; i < MAX_PARTS; i++) {
    headers.push(clearCookie(`${name}.${i}`));
  }
  return headers;
}
