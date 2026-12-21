import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, test, vi } from "vitest";

import { signInOn401, signInUrl } from "../api/client";
import { ApiError, unwrap } from "../api/problem";
import { ProblemMessage } from "../components/ProblemMessage";
import { NO_PERMISSION, PLATFORM_ADMIN, PLATFORM_SUPPORT } from "../test/fixtures";
import { renderAt, stubApi } from "../test/render";
import { Can, MeProvider } from "./session";

// Spec 010, task T06: TS-010-40 (shell part), TS-010-44.

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("shell", () => {
  test("TS-010-40 the signed-in frame: navigation, the user's name, sign-out; the operator page lists exactly the permissions", async () => {
    const seen = stubApi({ "/api/v1/me": [200, PLATFORM_ADMIN] });

    renderAt("/operator");

    expect(await screen.findByRole("heading", { level: 1, name: "Operator" })).toBeTruthy();
    const nav = screen.getByRole("navigation", { name: "Main" });
    for (const label of ["Tenants", "Jobs", "Migrations", "Operator"]) {
      expect(nav.textContent).toContain(label);
    }
    expect(screen.getAllByText("Avery Admin").length).toBeGreaterThan(0);
    expect(screen.getByRole("button", { name: "Sign out" }).closest("form")?.getAttribute("action")).toBe("/auth/logout");
    const permissions = screen.getByRole("list", { name: "Permissions" });
    expect([...permissions.querySelectorAll("li")].map((li) => li.textContent)).toEqual(PLATFORM_ADMIN.permissions);
    expect(new URL(seen[0]!.url).pathname).toBe("/api/v1/me");
  });

  test("TS-010-40 <Can> shows an action only with its permission", () => {
    for (const [me, shown] of [[PLATFORM_ADMIN, true], [PLATFORM_SUPPORT, false], [NO_PERMISSION, false]] as const) {
      render(
        <MeProvider me={me}>
          <Can permission="tenant:suspend">
            <button type="button">Suspend</button>
          </Can>
        </MeProvider>,
      );
      expect(screen.queryByRole("button", { name: "Suspend" }) !== null).toBe(shown);
      cleanup();
    }
  });

  test("TS-010-40 a user with no permission still sees the pages", async () => {
    stubApi({ "/api/v1/me": [200, NO_PERMISSION] });

    renderAt("/operator");

    expect(await screen.findByRole("heading", { level: 1, name: "Operator" })).toBeTruthy();
  });

  test("TS-010-40 an unknown address shows the not-found page inside the frame", async () => {
    stubApi({ "/api/v1/me": [200, PLATFORM_SUPPORT] });

    renderAt("/no/such/page");

    expect(await screen.findByRole("heading", { level: 1, name: "Page not found" })).toBeTruthy();
    expect(screen.getByRole("navigation", { name: "Main" })).toBeTruthy();
  });

  test("TS-010-40 the signed-out page does not ask who is signed in", async () => {
    const seen = stubApi({});

    renderAt("/signed-out");

    expect(await screen.findByRole("heading", { level: 1, name: "Signed out" })).toBeTruthy();
    expect(screen.getByRole("link", { name: "Sign in again" }).getAttribute("href")).toMatch(/^\/auth\/login/);
    expect(seen).toHaveLength(0);
  });
});

describe("problems and sign-in", () => {
  test("TS-010-44 a problem is shown by title and detail only", () => {
    render(<ProblemMessage error={new ApiError(409, { type: "/problems/invalid-transition", title: "Status change not allowed", detail: "The tenant is not active.", status: 409 })} />);

    const alert = screen.getByRole("alert");
    expect(alert.textContent).toBe("Status change not allowed" + "The tenant is not active.");
    expect(alert.textContent).not.toContain("/problems/");
  });

  test("TS-010-44 anything that is not a problem gets a generic message, never its text", () => {
    render(<ProblemMessage error={new Error("java.lang.NullPointerException at com.cip...")} />);

    expect(screen.getByRole("alert").textContent).not.toContain("NullPointer");
    expect(screen.getByRole("alert").textContent).toContain("Something went wrong");
  });

  test("TS-010-44 a failure on the frame's /me call is shown as a problem", async () => {
    stubApi({ "/api/v1/me": [503, { type: "/problems/service-unavailable", title: "Service temporarily unavailable", detail: "Try again later.", status: 503 }] });

    renderAt("/operator");

    expect((await screen.findByRole("alert")).textContent).toContain("Service temporarily unavailable");
  });

  test("TS-010-44 a 401 sends the browser to sign-in with the current relative path", async () => {
    const navigate = vi.fn();
    const middleware = signInOn401(navigate, () => ({ pathname: "/tenants/42", search: "?tab=jobs" }));

    const response = new Response("{}", { status: 401 });
    await middleware.onResponse?.({ response } as never);

    expect(navigate).toHaveBeenCalledWith("/auth/login?returnTo=%2Ftenants%2F42%3Ftab%3Djobs");
    expect(signInUrl({ pathname: "/", search: "" })).toBe("/auth/login?returnTo=%2F");
  });

  test("TS-010-44 unwrap throws an ApiError carrying the problem", () => {
    const response = new Response(null, { status: 412 });
    expect(() => unwrap({ error: { title: "Resource changed since it was read" }, response })).toThrow(ApiError);
    try {
      unwrap({ error: { title: "Resource changed since it was read" }, response });
    } catch (error) {
      expect((error as ApiError).status).toBe(412);
      expect((error as ApiError).problem?.title).toBe("Resource changed since it was read");
    }
  });
});
