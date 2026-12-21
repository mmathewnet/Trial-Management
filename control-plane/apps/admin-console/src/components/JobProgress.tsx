import { useEffect, useRef } from "react";
import { Link } from "react-router";

import { FINISHED_JOB, useJob } from "../api/tenants";
import { ProblemMessage } from "./ProblemMessage";
import { StatusBadge } from "./StatusBadge";

/**
 * A running job and its steps, polled until it ends (TS-010-43). Announced politely to screen readers; calls
 * onFinished once when it ends.
 */
export function JobProgress({ jobId, onFinished }: { jobId: string; onFinished?: (status: string) => void }) {
  const job = useJob(jobId);
  const reported = useRef(false);
  const status = job.data?.status;

  useEffect(() => {
    if (status !== undefined && FINISHED_JOB.has(status) && !reported.current) {
      reported.current = true;
      onFinished?.(status);
    }
  }, [status, onFinished]);

  if (job.isError) return <ProblemMessage error={job.error} />;
  return (
    <div className="job-progress" aria-live="polite">
      <p>
        <Link to={`/jobs/${jobId}`}>Job {job.data?.type ?? ""}</Link> <StatusBadge status={status ?? "QUEUED"} />
      </p>
      {job.data?.steps !== undefined && job.data.steps.length > 0 && (
        <ol className="steps">
          {job.data.steps.map((step) => (
            <li key={step.name}>
              {step.name} <StatusBadge status={step.status} />
            </li>
          ))}
        </ol>
      )}
      {job.data?.lastError !== undefined && <p className="muted">Last error: {job.data.lastError}</p>}
    </div>
  );
}
