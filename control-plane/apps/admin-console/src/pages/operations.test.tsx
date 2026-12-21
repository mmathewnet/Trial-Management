import { cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, test, vi } from "vitest";

import { JOB_ID, JOB_LIST, MIGRATION_STATUS, PLATFORM_ADMIN, PLATFORM_SUPPORT, WAVE_ID, job, wave } from "../test/fixtures";
import { renderAt, requestsTo, stubApi } from "../test/render";

// Spec 010, task T08: TS-010-40 (jobs and migrations), TS-010-43 (retry, start wave).

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("jobs", () => {
  test("TS-010-40 a failed job offers retry to a Platform admin, not to Platform support", async () => {
    stubApi({ "/api/v1/me": [200, PLATFORM_ADMIN], [`/api/v1/jobs/${JOB_ID}`]: [200, job("FAILED")] });
    renderAt(`/jobs/${JOB_ID}`);
    expect(await screen.findByRole("button", { name: "Retry" })).toBeTruthy();
    cleanup();

    stubApi({ "/api/v1/me": [200, PLATFORM_SUPPORT], [`/api/v1/jobs/${JOB_ID}`]: [200, job("FAILED")] });
    renderAt(`/jobs/${JOB_ID}`);
    expect(await screen.findByRole("heading", { level: 2, name: "Steps" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
  });

  test("TS-010-43 retry → 202, the job is polled again until it ends", async () => {
    const seen = stubApi({
      "/api/v1/me": [200, PLATFORM_ADMIN],
      [`GET /api/v1/jobs/${JOB_ID}`]: (_r, call) => [200, job(call === 0 ? "FAILED" : call === 1 ? "RUNNING" : "SUCCEEDED")],
      [`POST /api/v1/jobs/${JOB_ID}:retry`]: [202, job("QUEUED")],
    });
    const user = userEvent.setup();
    renderAt(`/jobs/${JOB_ID}`);

    await user.click(await screen.findByRole("button", { name: "Retry" }));

    expect(await screen.findByText("The job was queued again from its failed step.")).toBeTruthy();
    expect(requestsTo(seen, "POST", `/api/v1/jobs/${JOB_ID}:retry`)).toHaveLength(1);
    await waitFor(() => expect(screen.getAllByText("SUCCEEDED").length).toBeGreaterThan(0), { timeout: 5000 });
  });

  test("TS-010-45 job filters are sent to the API", async () => {
    const seen = stubApi({ "/api/v1/me": [200, PLATFORM_SUPPORT], "GET /api/v1/jobs": [200, JOB_LIST] });
    const user = userEvent.setup();
    renderAt("/jobs");

    expect(await screen.findByRole("link", { name: "PROVISION" })).toBeTruthy();
    await user.selectOptions(screen.getByLabelText("Type"), "MIGRATE");
    await user.selectOptions(screen.getByLabelText("Status"), "FAILED");
    await user.click(screen.getByRole("button", { name: "Filter" }));

    await waitFor(() => {
      const last = new URL(requestsTo(seen, "GET", "/api/v1/jobs").at(-1)!.url);
      expect(last.searchParams.get("type")).toBe("MIGRATE");
      expect(last.searchParams.get("status")).toBe("FAILED");
    });
  });
});

describe("migrations", () => {
  test("TS-010-40 start wave for a Platform admin only; the status shows versions and tenants", async () => {
    stubApi({ "/api/v1/me": [200, PLATFORM_SUPPORT], "/api/v1/migrations/status": [200, MIGRATION_STATUS] });
    renderAt("/migrations");
    expect(await screen.findByText("Latest tenant schema version:")).toBeTruthy();
    expect(screen.getByRole("link", { name: "globex" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Start wave" })).toBeNull();
    cleanup();

    stubApi({ "/api/v1/me": [200, PLATFORM_ADMIN], "/api/v1/migrations/status": [200, MIGRATION_STATUS] });
    renderAt("/migrations");
    expect(await screen.findByRole("button", { name: "Start wave" })).toBeTruthy();
  });

  test("TS-010-43 start wave → 202, the wave opens; target version defaults to the latest", async () => {
    const seen = stubApi({
      "/api/v1/me": [200, PLATFORM_ADMIN],
      "/api/v1/migrations/status": [200, MIGRATION_STATUS],
      "POST /api/v1/migrations/waves": [202, wave("RUNNING")],
      [`/api/v1/migrations/waves/${WAVE_ID}`]: [200, wave("RUNNING")],
    });
    const user = userEvent.setup();
    renderAt("/migrations");

    await user.click(await screen.findByRole("button", { name: "Start wave" }));
    const dialog = await screen.findByRole("dialog", { name: "Start migration wave" });
    expect((screen.getByLabelText("Target version") as HTMLInputElement).value).toBe("3");
    await user.type(screen.getByLabelText("Batch size"), "20");
    await user.click(screen.getByRole("button", { name: "Start" }));

    expect(await screen.findByRole("heading", { level: 1, name: "Migration wave to version 3" })).toBeTruthy();
    expect(await requestsTo(seen, "POST", "/api/v1/migrations/waves")[0]!.json()).toEqual({ targetVersion: 3, batchSize: 20 });
    expect(dialog.isConnected).toBe(false);
  });

  test("TS-010-40 a running wave offers pause, a paused one resume (Platform admin); support sees neither", async () => {
    stubApi({ "/api/v1/me": [200, PLATFORM_ADMIN], [`GET /api/v1/migrations/waves/${WAVE_ID}`]: (_r, call) => [200, wave(call === 0 ? "PAUSED" : "RUNNING")], [`POST /api/v1/migrations/waves/${WAVE_ID}:resume`]: [200, wave("RUNNING")] });
    const user = userEvent.setup();
    renderAt(`/migrations/waves/${WAVE_ID}`);

    expect(await screen.findByText("Canary failed")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Resume" }));
    expect(await screen.findByRole("button", { name: "Pause" })).toBeTruthy();
    cleanup();

    stubApi({ "/api/v1/me": [200, PLATFORM_SUPPORT], [`/api/v1/migrations/waves/${WAVE_ID}`]: [200, wave("RUNNING")] });
    renderAt(`/migrations/waves/${WAVE_ID}`);
    expect(await screen.findByRole("heading", { level: 1, name: "Migration wave to version 3" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Pause" })).toBeNull();
  });

  test("010-T08 open a wave by its id; a malformed id is refused in place", async () => {
    stubApi({ "/api/v1/me": [200, PLATFORM_SUPPORT], "/api/v1/migrations/status": [200, MIGRATION_STATUS], [`/api/v1/migrations/waves/${WAVE_ID}`]: [200, wave("COMPLETED")] });
    const user = userEvent.setup();
    renderAt("/migrations");

    await user.type(await screen.findByLabelText("Open a wave"), "not-an-id");
    await user.click(screen.getByRole("button", { name: "Open" }));
    expect(screen.getByText(/A wave id: 36 characters/)).toBeTruthy();

    await user.clear(screen.getByLabelText("Open a wave"));
    await user.type(screen.getByLabelText("Open a wave"), WAVE_ID);
    await user.click(screen.getByRole("button", { name: "Open" }));
    expect(await screen.findByRole("heading", { level: 1, name: "Migration wave to version 3" })).toBeTruthy();
  });
});
