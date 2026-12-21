import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { api } from "./client";
import { unwrap } from "./problem";
import type { components } from "./schema";

// Jobs and migrations for the console (spec 010 plan D11), through the typed client (AC-010-2).

export type WaveView = components["schemas"]["WaveView"];
export type MigrationStatus = components["schemas"]["MigrationStatus"];
export type StartWaveRequest = components["schemas"]["StartWaveRequest"];

export const JOB_TYPES = ["PROVISION", "MIGRATE", "IDENTITY"] as const;
export const JOB_STATUSES = ["QUEUED", "RUNNING", "SUCCEEDED", "FAILED"] as const;
export const MIGRATION_STATUSES = ["CURRENT", "MIGRATING", "MIGRATION_FAILED"] as const;

export function useJobList(params: { type?: string; status?: string; after?: string }) {
  return useQuery({
    queryKey: ["jobs", params],
    queryFn: async () =>
      unwrap(
        await api.GET("/api/v1/jobs", {
          params: {
            query: {
              ...(params.type ? { type: params.type } : {}),
              ...(params.status ? { status: params.status } : {}),
              ...(params.after ? { "page[after]": params.after } : {}),
            },
          },
        }),
      ),
  });
}

export function useRetryJob(id: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: async () => unwrap(await api.POST("/api/v1/jobs/{id}:retry", { params: { path: { id } } })),
    onSettled: () => Promise.all([client.invalidateQueries({ queryKey: ["job", id] }), client.invalidateQueries({ queryKey: ["jobs"] })]),
  });
}

export function useMigrationStatus(params: { version?: string; status?: string; after?: string }) {
  return useQuery({
    queryKey: ["migrations", params],
    queryFn: async () =>
      unwrap(
        await api.GET("/api/v1/migrations/status", {
          params: {
            query: {
              ...(params.version ? { version: params.version } : {}),
              ...(params.status ? { status: params.status } : {}),
              ...(params.after ? { "page[after]": params.after } : {}),
            },
          },
        }),
      ),
  });
}

/** A wave, refreshed every two seconds while it runs. */
export function useWave(id: string, pollMs = 2000) {
  return useQuery({
    queryKey: ["wave", id],
    queryFn: async () => unwrap(await api.GET("/api/v1/migrations/waves/{id}", { params: { path: { id } } })),
    refetchInterval: (query) => (query.state.data?.status === "RUNNING" ? pollMs : false),
  });
}

export function useStartWave() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (body: StartWaveRequest) => unwrap(await api.POST("/api/v1/migrations/waves", { body })),
    onSettled: () => client.invalidateQueries({ queryKey: ["migrations"] }),
  });
}

export function useWaveAction(id: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (action: "pause" | "resume") =>
      unwrap(
        action === "pause"
          ? await api.POST("/api/v1/migrations/waves/{id}:pause", { params: { path: { id } } })
          : await api.POST("/api/v1/migrations/waves/{id}:resume", { params: { path: { id } } }),
      ),
    onSuccess: (wave) => client.setQueryData(["wave", id], wave),
    onSettled: () => client.invalidateQueries({ queryKey: ["wave", id] }),
  });
}
