import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, test, vi } from "vitest";

import { ACME_ID, HISTORY, IDENTITY, JOB_ID, PLATFORM_ADMIN, PLATFORM_SUPPORT, SUMMARIES, job, tenant } from "../../test/fixtures";
import { renderAt, requestsTo, stubApi, type Handler } from "../../test/render";
import { validate } from "./CreateTenantPage";

// Spec 010, task T07: TS-010-40, TS-010-41, TS-010-42, TS-010-43, TS-010-45.

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const DETAIL = `/api/v1/tenants/${ACME_ID}`;

function detailRoutes(status: string, me = PLATFORM_ADMIN, extra: Record<string, Handler> = {}): Record<string, Handler> {
  return {
    "/api/v1/me": [200, me],
    [`GET ${DETAIL}`]: [200, tenant(status), { ETag: "\"4\"" }],
    [`${DETAIL}/history`]: [200, HISTORY],
    [`${DETAIL}/identity`]: [200, IDENTITY],
    "GET /api/v1/jobs": [200, { items: [], page: {} }],
    ...extra,
  };
}

describe("tenant detail", () => {
  test("TS-010-40 a Platform admin sees suspend, repair and password reset on an active tenant", async () => {
    stubApi(detailRoutes("ACTIVE"));
    renderAt(`/tenants/${ACME_ID}`);

    expect(await screen.findByRole("heading", { level: 1, name: "Acme Labs" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Suspend" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Reactivate" })).toBeNull();
    expect(await screen.findByRole("button", { name: "Repair sign-in" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Send password reset" })).toBeTruthy();
  });

  test("TS-010-40 a suspended tenant offers reactivate, not suspend", async () => {
    stubApi(detailRoutes("SUSPENDED"));
    renderAt(`/tenants/${ACME_ID}`);

    expect(await screen.findByRole("button", { name: "Reactivate" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Suspend" })).toBeNull();
  });

  test("TS-010-40 Platform support sees the tenant and its sign-in status but no action", async () => {
    stubApi(detailRoutes("ACTIVE", PLATFORM_SUPPORT));
    renderAt(`/tenants/${ACME_ID}`);

    expect(await screen.findByRole("heading", { level: 2, name: "Sign-in" })).toBeTruthy();
    expect(await screen.findByText("Present")).toBeTruthy();
    for (const name of ["Suspend", "Reactivate", "Repair sign-in", "Send password reset"]) {
      expect(screen.queryByRole("button", { name })).toBeNull();
    }
  });
});

describe("create tenant", () => {
  test.each([
    [{ slug: "ab" }, ["slug"]],
    [{ slug: "acme--labs" }, ["slug"]],
    [{ slug: "acme-" }, ["slug"]],
    [{ slug: "1acme" }, ["slug"]],
    [{ displayName: "" }, ["displayName"]],
    [{ firstAdminEmail: "not-an-email" }, ["firstAdminEmail"]],
    [{ planCode: " " }, ["planCode"]],
    [{}, []],
  ])("TS-010-41 client checks mirror the API: %j → %j", (change, fields) => {
    const values = { slug: "acme-labs", displayName: "Acme Labs", planCode: "growth", firstAdminEmail: "a@acme.example", ...change };
    expect(Object.keys(validate(values)).sort()).toEqual([...fields].sort());
  });

  async function fill(user: ReturnType<typeof userEvent.setup>, slug = "acme-labs") {
    await user.type(await screen.findByLabelText("Slug"), slug);
    await user.type(screen.getByLabelText("Name"), "Acme Labs");
    await user.type(screen.getByLabelText("First admin's email"), "admin@acme.example");
  }

  test("TS-010-41 invalid input is shown next to its field and nothing is sent", async () => {
    const seen = stubApi({ "/api/v1/me": [200, PLATFORM_ADMIN] });
    const user = userEvent.setup();
    renderAt("/tenants/new");

    await user.type(await screen.findByLabelText("Slug"), "AB");
    await user.click(screen.getByRole("button", { name: "Create tenant" }));

    expect(screen.getByLabelText("Slug").getAttribute("aria-invalid")).toBe("true");
    expect(screen.getByText(/3 to 31 characters/)).toBeTruthy();
    expect(screen.getByLabelText("Slug")).toBe(document.activeElement);
    expect(requestsTo(seen, "POST", "/api/v1/tenants")).toHaveLength(0);
  });

  test("TS-010-41 the API's field errors are shown next to their fields", async () => {
    stubApi({
      "/api/v1/me": [200, PLATFORM_ADMIN],
      "POST /api/v1/tenants": [422, { type: "/problems/validation-error", title: "Request is not valid", status: 422, errors: [{ field: "planCode", message: "must be one of starter, growth, enterprise" }] }],
    });
    const user = userEvent.setup();
    renderAt("/tenants/new");
    await fill(user);

    await user.click(screen.getByRole("button", { name: "Create tenant" }));

    expect(await screen.findByText("must be one of starter, growth, enterprise")).toBeTruthy();
    expect(screen.getByLabelText("Plan").getAttribute("aria-invalid")).toBe("true");
  });

  test("TS-010-41 one Idempotency-Key per submission; the same key when the same values are retried after a network error", async () => {
    let attempt = 0;
    const keys: string[] = [];
    stubApi({ "/api/v1/me": [200, PLATFORM_ADMIN] });
    const original = globalThis.fetch;
    vi.stubGlobal("fetch", async (request: Request) => {
      if (request.method === "POST") {
        keys.push(request.headers.get("Idempotency-Key") ?? "");
        attempt++;
        if (attempt === 1) throw new TypeError("Failed to fetch");
        return new Response(JSON.stringify({ type: "/problems/slug-taken", title: "Slug already in use", status: 409 }), { status: 409, headers: { "Content-Type": "application/problem+json" } });
      }
      return original(request);
    });
    const user = userEvent.setup();
    renderAt("/tenants/new");
    await fill(user);

    await user.click(screen.getByRole("button", { name: "Create tenant" }));
    await screen.findByRole("alert");
    await user.click(screen.getByRole("button", { name: "Create tenant" }));
    expect(await screen.findByText("Slug already in use")).toBeTruthy();
    await user.clear(screen.getByLabelText("Slug"));
    await user.type(screen.getByLabelText("Slug"), "acme-two");
    await user.click(screen.getByRole("button", { name: "Create tenant" }));

    await waitFor(() => expect(keys).toHaveLength(3));
    expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/);
    expect(keys[1]).toBe(keys[0]);
    expect(keys[2]).not.toBe(keys[1]);
  });

  test("TS-010-43 a created tenant opens with its provisioning job, polled until it ends; then the tenant is reloaded", async () => {
    let tenantReads = 0;
    const seen = stubApi({
      ...detailRoutes("PROVISIONING"),
      [`GET ${DETAIL}`]: () => [200, tenant(tenantReads++ === 0 ? "PROVISIONING" : "ACTIVE"), { ETag: "\"2\"" }],
      "POST /api/v1/tenants": [202, { tenantId: ACME_ID, jobId: JOB_ID, status: "REQUESTED" }, { Location: DETAIL }],
      [`/api/v1/jobs/${JOB_ID}`]: (_r, call) => [200, job(call === 0 ? "RUNNING" : "SUCCEEDED")],
    });
    const user = userEvent.setup();
    renderAt("/tenants/new");
    await fill(user);

    await user.click(screen.getByRole("button", { name: "Create tenant" }));

    expect(await screen.findByRole("heading", { level: 2, name: "Current job" })).toBeTruthy();
    await waitFor(() => expect(requestsTo(seen, "GET", `/api/v1/jobs/${JOB_ID}`).length).toBeGreaterThanOrEqual(2), { timeout: 4000 });
    await waitFor(() => expect(screen.getAllByText("ACTIVE").length).toBeGreaterThan(0), { timeout: 4000 });
  });
});

describe("suspend and reactivate", () => {
  async function openSuspend(user: ReturnType<typeof userEvent.setup>) {
    await user.click(await screen.findByRole("button", { name: "Suspend" }));
    return screen.findByRole("dialog", { name: "Suspend tenant" });
  }

  test("TS-010-42 a reason is required; the detail's ETag is sent as If-Match", async () => {
    const seen = stubApi(detailRoutes("ACTIVE", PLATFORM_ADMIN, { [`POST ${DETAIL}:suspend`]: [200, tenant("SUSPENDED"), { ETag: "\"5\"" }] }));
    const user = userEvent.setup();
    renderAt(`/tenants/${ACME_ID}`);
    const dialog = await openSuspend(user);

    await user.click(within(dialog).getByRole("button", { name: "Suspend" }));
    expect(within(dialog).getByText(/Give a reason/)).toBeTruthy();
    expect(requestsTo(seen, "POST", `${DETAIL}:suspend`)).toHaveLength(0);

    await user.type(within(dialog).getByLabelText("Reason"), "Unpaid invoice");
    await user.click(within(dialog).getByRole("button", { name: "Suspend" }));

    await waitFor(() => expect(requestsTo(seen, "POST", `${DETAIL}:suspend`)).toHaveLength(1));
    const sent = requestsTo(seen, "POST", `${DETAIL}:suspend`)[0]!;
    expect(sent.headers.get("If-Match")).toBe("\"4\"");
    expect(await sent.json()).toEqual({ reason: "Unpaid invoice" });
  });

  test("TS-010-42 412 → 'changed by someone else' and the tenant reloaded", async () => {
    const seen = stubApi(detailRoutes("ACTIVE", PLATFORM_ADMIN, {
      [`POST ${DETAIL}:suspend`]: [412, { type: "/problems/precondition-failed", title: "Resource changed since it was read", status: 412 }],
    }));
    const user = userEvent.setup();
    renderAt(`/tenants/${ACME_ID}`);
    const dialog = await openSuspend(user);
    const readsBefore = requestsTo(seen, "GET", DETAIL).length;

    await user.type(within(dialog).getByLabelText("Reason"), "Unpaid invoice");
    await user.click(within(dialog).getByRole("button", { name: "Suspend" }));

    expect(await within(dialog).findByText("Changed by someone else")).toBeTruthy();
    await waitFor(() => expect(requestsTo(seen, "GET", DETAIL).length).toBeGreaterThan(readsBefore));
  });

  test("TS-010-42 409 → the problem's detail", async () => {
    stubApi(detailRoutes("ACTIVE", PLATFORM_ADMIN, {
      [`POST ${DETAIL}:suspend`]: [409, { type: "/problems/invalid-transition", title: "Status change not allowed", detail: "The tenant's current status does not allow this change.", status: 409 }],
    }));
    const user = userEvent.setup();
    renderAt(`/tenants/${ACME_ID}`);
    const dialog = await openSuspend(user);

    await user.type(within(dialog).getByLabelText("Reason"), "Unpaid invoice");
    await user.click(within(dialog).getByRole("button", { name: "Suspend" }));

    expect(await within(dialog).findByText("The tenant's current status does not allow this change.")).toBeTruthy();
  });
});

describe("tenant list", () => {
  function listRoutes(handler: Handler): Record<string, Handler> {
    return { "/api/v1/me": [200, PLATFORM_SUPPORT], "GET /api/v1/tenants": handler };
  }

  test("TS-010-45 search and status filter are sent to the API; results link to their tenants", async () => {
    const seen = stubApi(listRoutes([200, { items: SUMMARIES, page: {} }]));
    const user = userEvent.setup();
    renderAt("/tenants");

    expect(await screen.findByRole("link", { name: "Acme Labs" })).toBeTruthy();
    expect(screen.getByRole("link", { name: "Acme Labs" }).getAttribute("href")).toBe(`/tenants/${ACME_ID}`);
    await user.type(screen.getByLabelText("Name or slug"), "acme");
    await user.selectOptions(screen.getByLabelText("Status"), "ACTIVE");
    await user.click(screen.getByRole("button", { name: "Search" }));

    await waitFor(() => {
      const last = new URL(requestsTo(seen, "GET", "/api/v1/tenants").at(-1)!.url);
      expect(last.searchParams.get("query")).toBe("acme");
      expect(last.searchParams.get("status")).toBe("ACTIVE");
    });
  });

  test("TS-010-45 a deep link with filters loads them; cursor paging goes forward and back", async () => {
    const seen = stubApi(listRoutes((request) => {
      const after = new URL(request.url).searchParams.get("page[after]");
      return after === null ? [200, { items: SUMMARIES.slice(0, 1), page: { next: "c1" } }]
        : after === "c1" ? [200, { items: SUMMARIES.slice(1), page: { next: "c2" } }]
        : [200, { items: [], page: {} }];
    }));
    const user = userEvent.setup();
    renderAt("/tenants?q=a&status=ACTIVE");

    expect(await screen.findByRole("link", { name: "Acme Labs" })).toBeTruthy();
    expect((screen.getByLabelText("Name or slug") as HTMLInputElement).value).toBe("a");
    expect(new URL(requestsTo(seen, "GET", "/api/v1/tenants")[0]!.url).searchParams.get("status")).toBe("ACTIVE");
    expect(screen.queryByRole("button", { name: "Previous page" })).toBeNull();

    await user.click(screen.getByRole("button", { name: "Next page" }));
    expect(await screen.findByRole("link", { name: "Globex" })).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Next page" }));
    expect(await screen.findByText("No tenants match.")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Previous page" }));
    expect(await screen.findByRole("link", { name: "Globex" })).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Previous page" }));
    expect(await screen.findByRole("link", { name: "Acme Labs" })).toBeTruthy();
    expect(new URL(requestsTo(seen, "GET", "/api/v1/tenants").at(-1)!.url).searchParams.get("page[after]")).toBeNull();
  });

  test("TS-010-45 empty and error states; Platform support has no create button", async () => {
    stubApi(listRoutes([503, { type: "/problems/service-unavailable", title: "Service temporarily unavailable", detail: "Try again later.", status: 503 }]));
    renderAt("/tenants");

    expect((await screen.findByRole("alert")).textContent).toContain("Service temporarily unavailable");
    expect(screen.queryByRole("link", { name: "Create tenant" })).toBeNull();
    fireEvent.click(document.body);
  });
});
