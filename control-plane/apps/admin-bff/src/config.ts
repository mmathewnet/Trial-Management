// Configuration from the environment (spec 010 plan D14). Nothing environment-specific is hard-coded.

export interface BffConfig {
  /** Base URL operators open, e.g. https://admin.cip.example; redirect URIs and the CSRF origin come from it. */
  publicUrl: URL;
  /** Keycloak issuer of the platform realm, e.g. https://id.cip.example/realms/platform. */
  issuer: URL;
  clientId: string;
  clientSecret: string;
  /** 32-byte AES-256-GCM key for session cookies. */
  sessionKey: Buffer;
  /** Control-plane API base URL, e.g. http://control-plane-api:8080. */
  apiUrl: URL;
  /** Built console (admin-console/dist); absent in tests. */
  staticDir?: string;
  port: number;
}

export class ConfigError extends Error {}

export function configFromEnv(env: NodeJS.ProcessEnv = process.env): BffConfig {
  const required = (name: string): string => {
    const value = env[name];
    if (value === undefined || value.trim() === "") {
      throw new ConfigError(`${name} is required`);
    }
    return value.trim();
  };
  const url = (name: string): URL => {
    try {
      return new URL(required(name));
    } catch (error) {
      if (error instanceof ConfigError) throw error;
      throw new ConfigError(`${name} is not a URL`);
    }
  };
  const sessionKey = Buffer.from(required("CP_BFF_SESSION_KEY"), "base64");
  if (sessionKey.length !== 32) {
    throw new ConfigError("CP_BFF_SESSION_KEY must be 32 bytes, base64-encoded (openssl rand -base64 32)");
  }
  const publicUrl = url("CP_BFF_PUBLIC_URL");
  if (publicUrl.pathname !== "/" || publicUrl.search !== "") {
    throw new ConfigError("CP_BFF_PUBLIC_URL must be an origin without path, e.g. https://admin.cip.example");
  }
  const config: BffConfig = {
    publicUrl,
    issuer: url("CP_BFF_ISSUER"),
    clientId: required("CP_BFF_CLIENT_ID"),
    clientSecret: required("CP_BFF_CLIENT_SECRET"),
    sessionKey,
    apiUrl: url("CP_API_URL"),
    port: Number(env["PORT"] ?? "3000"),
  };
  const staticDir = env["CP_BFF_STATIC_DIR"];
  if (staticDir !== undefined && staticDir.trim() !== "") {
    config.staticDir = staticDir.trim();
  }
  return config;
}

/** Plain http is accepted only for a local Keycloak (developer machine, tests); everywhere else https. */
export function isLocal(url: URL): boolean {
  return url.hostname === "localhost" || url.hostname === "127.0.0.1" || url.hostname === "[::1]";
}
