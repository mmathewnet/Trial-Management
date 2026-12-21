import { describe, expect, test } from "vitest";

import createClient from "openapi-fetch";

import type { paths } from "./schema";

describe("API client", () => {
  test("TS-010-02 calls documented paths on the console's own origin, with the session cookie", async () => {
    const seen: Request[] = [];
    const client = createClient<paths>({
      baseUrl: "http://console.test",
      credentials: "same-origin",
      fetch: async (request: Request) => {
        seen.push(request);
        return new Response(JSON.stringify({ items: [], page: { next: null } }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        });
      },
    });

    const { data } = await client.GET("/api/v1/jobs", { params: { query: { status: "FAILED" } } });

    expect(seen).toHaveLength(1);
    expect(new URL(seen[0]!.url).pathname).toBe("/api/v1/jobs");
    expect(new URL(seen[0]!.url).searchParams.get("status")).toBe("FAILED");
    expect(seen[0]!.credentials).toBe("same-origin");
    expect(data?.items).toEqual([]);
  });
});
