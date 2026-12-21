import { ApiError, type Problem } from "../api/problem";

/**
 * A failure as people should see it: the problem's title and detail, never a stack trace or raw response body
 * (TS-010-44, root CLAUDE.md §5.6).
 */
export function ProblemMessage({ error, problem }: { error?: unknown; problem?: Problem }) {
  const shown = problem ?? (error instanceof ApiError ? error.problem : undefined);
  const title = shown?.title ?? "Something went wrong";
  const detail = shown?.detail ?? "The request could not be completed. Try again later.";
  return (
    <div role="alert" className="problem">
      <p className="problem-title">{title}</p>
      <p>{detail}</p>
    </div>
  );
}
