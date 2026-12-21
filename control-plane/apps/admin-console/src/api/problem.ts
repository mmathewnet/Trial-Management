// RFC 9457 problem details as the API and the BFF send them. Only title and detail are shown to people (TS-010-44).

export interface Problem {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  errors?: { field?: string; message?: string }[];
}

export function asProblem(value: unknown): Problem | undefined {
  return typeof value === "object" && value !== null && ("title" in value || "type" in value) ? (value as Problem) : undefined;
}

/** A thrown API failure that keeps its problem body for display. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly problem: Problem | undefined,
  ) {
    super(problem?.title ?? `Request failed (${status})`);
    this.name = "ApiError";
  }
}

/** Unwraps an openapi-fetch result: the data, or an ApiError with the problem. */
export function unwrap<T>(result: { data?: T; error?: unknown; response: Response }): T {
  if (result.error !== undefined || !result.response.ok) {
    throw new ApiError(result.response.status, asProblem(result.error));
  }
  return result.data as T;
}
