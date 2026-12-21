import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { api } from "./client";
import { unwrap } from "./problem";
import type { components } from "./schema";

// Tenant data for the console (spec 010 plan D11): every call goes through the typed client (AC-010-2).

export type TenantSummary = components["schemas"]["TenantSummary"];
export type TenantDetail = components["schemas"]["TenantDetailResponse"];
export type HistoryEntry = components["schemas"]["StatusHistoryEntry"];
export type IdentityStatus = components["schemas"]["IdentityStatus"];
export type JobDetails = components["schemas"]["JobDetails"];
export type JobListItem = components["schemas"]["JobListItem"];
export type CreateTenantRequest = components["schemas"]["CreateTenantRequest"];
export type CreateTenantResponse = components["schemas"]["CreateTenantResponse"];

export const TENANT_STATUSES = ["REQUESTED", "PROVISIONING", "ACTIVE", "SUSPENDED", "FAILED"] as const;
export const FINISHED_JOB = new Set(["SUCCEEDED", "FAILED"]);

export interface TenantListParams {
  query?: string;
  status?: string;
  after?: string;
}

export function useTenantList(params: TenantListParams) {
  return useQuery({
    queryKey: ["tenants", params],
    queryFn: async () =>
      unwrap(
        await api.GET("/api/v1/tenants", {
          params: {
            query: {
              ...(params.query ? { query: params.query } : {}),
              ...(params.status ? { status: params.status } : {}),
              ...(params.after ? { "page[after]": params.after } : {}),
            },
          },
        }),
      ),
  });
}

/** The tenant and its ETag, for If-Match on suspend and reactivate (plan D8). */
export function useTenant(id: string) {
  return useQuery({
    queryKey: ["tenant", id],
    queryFn: async () => {
      const result = await api.GET("/api/v1/tenants/{id}", { params: { path: { id } } });
      const tenant = unwrap(result);
      return { tenant, etag: result.response.headers.get("ETag") ?? undefined };
    },
  });
}

export function useTenantHistory(id: string) {
  return useQuery({
    queryKey: ["tenant", id, "history"],
    queryFn: async () => unwrap(await api.GET("/api/v1/tenants/{id}/history", { params: { path: { id } } })),
  });
}

export function useTenantIdentity(id: string, enabled: boolean) {
  return useQuery({
    queryKey: ["tenant", id, "identity"],
    enabled,
    queryFn: async () => unwrap(await api.GET("/api/v1/tenants/{id}/identity", { params: { path: { id } } })),
  });
}

export function useTenantJobs(id: string) {
  return useQuery({
    queryKey: ["tenant", id, "jobs"],
    queryFn: async () =>
      unwrap(await api.GET("/api/v1/jobs", { params: { query: { tenantId: id, "page[size]": "10" } } })),
  });
}

/** A job, polled every second until it has finished (TS-010-43). */
export function useJob(id: string | undefined, pollMs = 1000) {
  return useQuery({
    queryKey: ["job", id],
    enabled: id !== undefined,
    queryFn: async () => unwrap(await api.GET("/api/v1/jobs/{id}", { params: { path: { id: id ?? "" } } })),
    refetchInterval: (query) => (query.state.data !== undefined && FINISHED_JOB.has(query.state.data.status ?? "") ? false : pollMs),
  });
}

export function useCreateTenant() {
  return useMutation({
    mutationFn: async ({ body, idempotencyKey }: { body: CreateTenantRequest; idempotencyKey: string }) =>
      unwrap(await api.POST("/api/v1/tenants", { params: { header: { "Idempotency-Key": idempotencyKey } }, body })),
  });
}

/** Everything the console shows about one tenant: reloaded after a change or a finished job. */
export function useRefreshTenant(id: string) {
  const client = useQueryClient();
  return () => Promise.all([client.invalidateQueries({ queryKey: ["tenant", id] }), client.invalidateQueries({ queryKey: ["tenants"] })]);
}

export function useChangeStatus(id: string) {
  const refresh = useRefreshTenant(id);
  return useMutation({
    mutationFn: async ({ action, reason, etag }: { action: "suspend" | "reactivate"; reason: string; etag: string | undefined }) => {
      const options = { params: { path: { id }, ...(etag === undefined ? {} : { header: { "If-Match": etag } }) }, body: { reason } };
      return unwrap(
        action === "suspend"
          ? await api.POST("/api/v1/tenants/{id}:suspend", options)
          : await api.POST("/api/v1/tenants/{id}:reactivate", options),
      );
    },
    onSettled: refresh,
  });
}

export function useRepairIdentity(id: string) {
  return useMutation({
    mutationFn: async () => unwrap(await api.POST("/api/v1/tenants/{id}/identity:repair", { params: { path: { id } } })),
  });
}

export function useResetCredentials(id: string) {
  return useMutation({
    mutationFn: async (userId: string) => {
      const result = await api.POST("/api/v1/tenants/{id}/users/{userId}:reset-credentials", { params: { path: { id, userId } } });
      unwrap(result);
      return true;
    },
  });
}
