import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { vi } from "vitest";

import { AppRoutes } from "../app/App";

export type Answer = [status: number, body?: unknown, headers?: Record<string, string>];
export type Handler = Answer | ((request: Request, call: number) => Answer | Promise<Answer>);

/**
 * Answers the console's API calls in component tests. Keys: "METHOD /path" or "/path" (any method); a handler gets
 * the request and how often this key was called before. Unknown calls → 404 problem. Returns every request seen.
 */
export function stubApi(routes: Record<string, Handler>): Request[] {
  const seen: Request[] = [];
  const calls = new Map<string, number>();
  vi.stubGlobal("fetch", async (request: Request) => {
    seen.push(request.clone());
    const path = new URL(request.url).pathname;
    const key = `${request.method} ${path}` in routes ? `${request.method} ${path}` : path;
    const handler = routes[key];
    const call = calls.get(key) ?? 0;
    calls.set(key, call + 1);
    const [status, body, headers] = handler === undefined
      ? ([404, { type: "/problems/not-found", title: "Resource not found", status: 404 }] as Answer)
      : typeof handler === "function" ? await handler(request, call) : handler;
    return new Response(body === undefined ? null : JSON.stringify(body), {
      status,
      headers: { "Content-Type": status >= 400 ? "application/problem+json" : "application/json", ...headers },
    });
  });
  return seen;
}

export function renderAt(path: string, state?: unknown) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[state === undefined ? path : { pathname: path, state }]}>
        <AppRoutes />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

export function requestsTo(seen: Request[], method: string, path: string): Request[] {
  return seen.filter((r) => r.method === method && new URL(r.url).pathname === path);
}
