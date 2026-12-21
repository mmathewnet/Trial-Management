import * as client from "openid-client";

import { type BffConfig, isLocal } from "./config.js";

// OpenID Connect relying party for realm "platform" (plan D3, D5): authorization code flow with PKCE S256, refresh,
// RP-initiated logout. openid-client checks state, nonce, the ID token's signature, issuer, audience and expiry.

export interface Tokens {
  accessToken: string;
  refreshToken: string;
  idToken: string;
  /** Epoch seconds. */
  accessExpiresAt: number;
  /** Epoch seconds; the session ends then. */
  sessionExpiresAt: number;
}

export interface LoginRequest {
  url: URL;
  verifier: string;
  state: string;
  nonce: string;
}

/** Keycloak's SSO session maximum (plan 003: 10 h), used when the token response gives no refresh expiry. */
const DEFAULT_SESSION_SECONDS = 10 * 3600;

export class Oidc {
  private constructor(
    private readonly configuration: client.Configuration,
    private readonly redirectUri: string,
  ) {}

  static async discover(config: BffConfig): Promise<Oidc> {
    const options: client.DiscoveryRequestOptions = isLocal(config.issuer)
      ? { execute: [client.allowInsecureRequests] }
      : {};
    const configuration = await client.discovery(config.issuer, config.clientId, config.clientSecret, undefined, options);
    return new Oidc(configuration, new URL("/auth/callback", config.publicUrl).toString());
  }

  async loginRequest(): Promise<LoginRequest> {
    const verifier = client.randomPKCECodeVerifier();
    const state = client.randomState();
    const nonce = client.randomNonce();
    const url = client.buildAuthorizationUrl(this.configuration, {
      redirect_uri: this.redirectUri,
      response_type: "code",
      scope: "openid",
      code_challenge: await client.calculatePKCECodeChallenge(verifier),
      code_challenge_method: "S256",
      state,
      nonce,
    });
    return { url, verifier, state, nonce };
  }

  /** Exchanges the code; throws if state, nonce, PKCE or the ID token do not check out. */
  async callback(currentUrl: URL, expected: { verifier: string; state: string; nonce: string }): Promise<Tokens> {
    const response = await client.authorizationCodeGrant(this.configuration, currentUrl, {
      pkceCodeVerifier: expected.verifier,
      expectedState: expected.state,
      expectedNonce: expected.nonce,
      idTokenExpected: true,
    });
    return toTokens(response);
  }

  async refresh(refreshToken: string, idToken: string): Promise<Tokens> {
    const response = await client.refreshTokenGrant(this.configuration, refreshToken);
    const tokens = toTokens(response, idToken);
    return tokens;
  }

  endSessionUrl(idToken: string, signedOutUrl: string): URL {
    return client.buildEndSessionUrl(this.configuration, {
      id_token_hint: idToken,
      post_logout_redirect_uri: signedOutUrl,
    });
  }
}

function toTokens(response: client.TokenEndpointResponse, previousIdToken?: string): Tokens {
  const now = Math.floor(Date.now() / 1000);
  const refreshToken = response.refresh_token;
  const idToken = response.id_token ?? previousIdToken;
  if (refreshToken === undefined || idToken === undefined) {
    throw new Error("Token response without refresh token or ID token");
  }
  const refreshExpiresIn = Number((response as Record<string, unknown>)["refresh_expires_in"] ?? DEFAULT_SESSION_SECONDS);
  return {
    accessToken: response.access_token,
    refreshToken,
    idToken,
    accessExpiresAt: now + (response.expires_in ?? 60),
    sessionExpiresAt: now + (refreshExpiresIn > 0 ? refreshExpiresIn : DEFAULT_SESSION_SECONDS),
  };
}
