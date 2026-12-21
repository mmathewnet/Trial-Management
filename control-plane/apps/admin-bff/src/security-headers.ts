// Security headers on every BFF response (spec 010 plan D12). A file of its own, without imports, so the console's
// page tests serve the console under exactly this policy (TS-010-05).

/**
 * @param signOutOrigin the identity provider's origin: the sign-out form is redirected there (Keycloak's end-session
 *                      page), and browsers apply form-action to a form's redirects too (found by the smoke test).
 */
export function securityHeaders(signOutOrigin: string): Record<string, string> {
  return {
    "content-security-policy":
      "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; " +
      `object-src 'none'; base-uri 'none'; form-action 'self' ${signOutOrigin}; frame-ancestors 'none'`,
    "strict-transport-security": "max-age=31536000; includeSubDomains",
    "x-content-type-options": "nosniff",
    // same-origin, not no-referrer: with no-referrer browsers send "Origin: null" on form posts (sign-out), which the
    // CSRF check must refuse (found by the smoke test). Other sites, Keycloak included, still get no referrer.
    "referrer-policy": "same-origin",
    "x-frame-options": "DENY",
    "cross-origin-opener-policy": "same-origin",
  };
}
