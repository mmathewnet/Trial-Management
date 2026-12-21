import { createHash, generateKeyPairSync, randomBytes, sign, type KeyObject } from "node:crypto";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { Writable } from "node:stream";

// Test doubles for the BFF (test spec section 2): an OIDC provider standing in for Keycloak's platform realm and the
// control-plane API. Both are real HTTP servers on 127.0.0.1, so the BFF's own HTTP code runs unchanged.

export const CLIENT_ID = "admin-console";
export const CLIENT_SECRET = "test-client-secret";
export const OPERATOR_EMAIL = "operator@example.test";

interface Authorization {
  challenge: string;
  nonce: string;
  redirectUri: string;
}

export interface TokenRequest {
  grantType: string;
  form: URLSearchParams;
  authorization: string | undefined;
}

async function readBody(request: IncomingMessage): Promise<Buffer> {
  const chunks: Buffer[] = [];
  for await (const chunk of request) {
    chunks.push(chunk as Buffer);
  }
  return Buffer.concat(chunks);
}

function listen(server: Server): Promise<string> {
  return new Promise((resolve) => {
    server.listen(0, "127.0.0.1", () => resolve(`http://127.0.0.1:${(server.address() as AddressInfo).port}`));
  });
}

function close(server: Server): Promise<void> {
  return new Promise((resolve) => server.close(() => resolve()));
}

export class FakeOidcProvider {
  readonly tokenRequests: TokenRequest[] = [];
  readonly issuedTokens: string[] = [];
  readonly codes: string[] = [];
  /** Seconds until an issued access token expires. */
  accessLifetime = 300;
  /** Extra characters in each access token, to test sessions larger than one cookie. */
  tokenPadding = 0;
  failRefresh = false;
  issuer = "";

  private readonly server: Server;
  private readonly privateKey: KeyObject;
  private readonly jwk: Record<string, unknown>;
  private readonly authorizations = new Map<string, Authorization>();
  private counter = 0;

  constructor() {
    const { privateKey, publicKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
    this.privateKey = privateKey;
    this.jwk = { ...(publicKey.export({ format: "jwk" }) as Record<string, unknown>), kid: "k1", alg: "RS256", use: "sig" };
    this.server = createServer((request, response) => void this.handle(request, response));
  }

  async start(): Promise<this> {
    this.issuer = `${await listen(this.server)}/realms/platform`;
    return this;
  }

  stop(): Promise<void> {
    return close(this.server);
  }

  /** The operator signs in at the authorization URL the BFF sent the browser to; returns the code. */
  approve(authorizationUrl: string): { code: string; state: string } {
    const url = new URL(authorizationUrl);
    const code = `code-${randomBytes(12).toString("hex")}`;
    this.authorizations.set(code, {
      challenge: url.searchParams.get("code_challenge") ?? "",
      nonce: url.searchParams.get("nonce") ?? "",
      redirectUri: url.searchParams.get("redirect_uri") ?? "",
    });
    this.codes.push(code);
    return { code, state: url.searchParams.get("state") ?? "" };
  }

  private async handle(request: IncomingMessage, response: ServerResponse): Promise<void> {
    const url = new URL(request.url ?? "/", this.issuer);
    const json = (status: number, body: unknown) => {
      response.writeHead(status, { "content-type": "application/json" });
      response.end(JSON.stringify(body));
    };
    if (url.pathname === "/realms/platform/.well-known/openid-configuration") {
      return json(200, {
        issuer: this.issuer,
        authorization_endpoint: `${this.issuer}/protocol/openid-connect/auth`,
        token_endpoint: `${this.issuer}/protocol/openid-connect/token`,
        jwks_uri: `${this.issuer}/protocol/openid-connect/certs`,
        end_session_endpoint: `${this.issuer}/protocol/openid-connect/logout`,
        response_types_supported: ["code"],
        subject_types_supported: ["public"],
        id_token_signing_alg_values_supported: ["RS256"],
        code_challenge_methods_supported: ["S256"],
        token_endpoint_auth_methods_supported: ["client_secret_post", "client_secret_basic"],
      });
    }
    if (url.pathname === "/realms/platform/protocol/openid-connect/certs") {
      return json(200, { keys: [this.jwk] });
    }
    if (url.pathname === "/realms/platform/protocol/openid-connect/token" && request.method === "POST") {
      const form = new URLSearchParams((await readBody(request)).toString("utf8"));
      const grantType = form.get("grant_type") ?? "";
      this.tokenRequests.push({ grantType, form, authorization: request.headers.authorization });
      if (grantType === "authorization_code") {
        const authorization = this.authorizations.get(form.get("code") ?? "");
        const verifier = form.get("code_verifier") ?? "";
        const challenge = createHash("sha256").update(verifier).digest("base64url");
        if (authorization === undefined || authorization.challenge !== challenge || authorization.redirectUri !== form.get("redirect_uri")) {
          return json(400, { error: "invalid_grant" });
        }
        this.authorizations.delete(form.get("code") ?? "");
        return json(200, this.tokens(authorization.nonce));
      }
      if (grantType === "refresh_token") {
        if (this.failRefresh || !this.issuedTokens.includes(form.get("refresh_token") ?? "")) {
          return json(400, { error: "invalid_grant" });
        }
        return json(200, this.tokens(undefined));
      }
      return json(400, { error: "unsupported_grant_type" });
    }
    return json(404, { error: "not_found" });
  }

  private tokens(nonce: string | undefined): Record<string, unknown> {
    const n = ++this.counter;
    const accessToken = `at${n}-${randomBytes(16).toString("hex")}${"x".repeat(this.tokenPadding)}`;
    const refreshToken = `rt${n}-${randomBytes(16).toString("hex")}`;
    const now = Math.floor(Date.now() / 1000);
    const idToken = this.jwt({
      iss: this.issuer, aud: CLIENT_ID, sub: "operator-1", iat: now, exp: now + 300, email: OPERATOR_EMAIL,
      ...(nonce === undefined ? {} : { nonce }),
    });
    this.issuedTokens.push(accessToken, refreshToken, idToken);
    return {
      access_token: accessToken, token_type: "Bearer", expires_in: this.accessLifetime, refresh_token: refreshToken,
      refresh_expires_in: 1800, id_token: idToken, scope: "openid",
    };
  }

  private jwt(claims: Record<string, unknown>): string {
    const part = (value: unknown) => Buffer.from(JSON.stringify(value)).toString("base64url");
    const input = `${part({ alg: "RS256", kid: "k1", typ: "JWT" })}.${part(claims)}`;
    return `${input}.${sign("RSA-SHA256", Buffer.from(input), this.privateKey).toString("base64url")}`;
  }
}

export interface ApiRequest {
  method: string;
  url: string;
  headers: IncomingMessage["headers"];
  body: Buffer;
}

export interface ApiAnswer {
  status: number;
  headers?: Record<string, string>;
  body?: string;
}

export class FakeApi {
  readonly requests: ApiRequest[] = [];
  answer: ApiAnswer = { status: 200, headers: { "content-type": "application/json" }, body: "{\"ok\":true}" };
  url = "";
  private readonly server: Server;

  constructor() {
    this.server = createServer((request, response) => {
      void readBody(request).then((body) => {
        this.requests.push({ method: request.method ?? "", url: request.url ?? "", headers: request.headers, body });
        response.writeHead(this.answer.status, this.answer.headers ?? {});
        response.end(this.answer.body ?? "");
      });
    });
  }

  async start(): Promise<this> {
    this.url = await listen(this.server);
    return this;
  }

  stop(): Promise<void> {
    return close(this.server);
  }
}

/** Collects the BFF's JSON log lines. */
export class LogCapture extends Writable {
  readonly lines: string[] = [];

  override _write(chunk: Buffer, _encoding: BufferEncoding, done: () => void): void {
    this.lines.push(chunk.toString("utf8"));
    done();
  }

  text(): string {
    return this.lines.join("");
  }
}
