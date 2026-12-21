import { createCipheriv, createDecipheriv, randomBytes } from "node:crypto";

// Authenticated encryption for cookie contents (plan D4): AES-256-GCM, a fresh 12-byte IV per seal, the cookie's
// purpose as additional data so a login cookie can never be read as a session. Format: base64url(iv | tag | data).

const IV_BYTES = 12;
const TAG_BYTES = 16;

export function seal(key: Buffer, purpose: string, value: unknown): string {
  const iv = randomBytes(IV_BYTES);
  const cipher = createCipheriv("aes-256-gcm", key, iv);
  cipher.setAAD(Buffer.from(purpose, "utf8"));
  const data = Buffer.concat([cipher.update(JSON.stringify(value), "utf8"), cipher.final()]);
  return Buffer.concat([iv, cipher.getAuthTag(), data]).toString("base64url");
}

/** The sealed value, or undefined if the text is not a seal of this key and purpose (tampered, foreign, garbage). */
export function unseal<T>(key: Buffer, purpose: string, text: string | undefined): T | undefined {
  if (text === undefined || text === "") {
    return undefined;
  }
  try {
    const raw = Buffer.from(text, "base64url");
    if (raw.length <= IV_BYTES + TAG_BYTES) {
      return undefined;
    }
    const decipher = createDecipheriv("aes-256-gcm", key, raw.subarray(0, IV_BYTES));
    decipher.setAAD(Buffer.from(purpose, "utf8"));
    decipher.setAuthTag(raw.subarray(IV_BYTES, IV_BYTES + TAG_BYTES));
    const plain = Buffer.concat([decipher.update(raw.subarray(IV_BYTES + TAG_BYTES)), decipher.final()]);
    return JSON.parse(plain.toString("utf8")) as T;
  } catch {
    return undefined;
  }
}
