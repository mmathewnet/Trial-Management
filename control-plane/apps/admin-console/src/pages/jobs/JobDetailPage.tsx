import { Link, useParams } from "react-router";

import { useRetryJob } from "../../api/operations";
import { useJob } from "../../api/tenants";
import { Can } from "../../app/session";
import { DateTime } from "../../components/DateTime";
import { Page } from "../../components/Page";
import { ProblemMessage } from "../../components/ProblemMessage";
import { StatusBadge } from "../../components/StatusBadge";

/** One job with its steps (FR-008-6); a failed job can be retried from its failed step (spec 002). */
export function JobDetailPage() {
  const { id = "" } = useParams();
  const job = useJob(id);
  const retry = useRetryJob(id);

  if (job.isPending) {
    return (
      <Page title="Job">
        <p role="status">Loading job…</p>
      </Page>
    );
  }
  if (job.isError) {
    return (
      <Page title="Job">
        <ProblemMessage error={job.error} />
        <p>
          <Link to="/jobs">Back to jobs</Link>
        </p>
      </Page>
    );
  }

  const j = job.data;
  return (
    <Page
      title={`Job ${j.type ?? ""}`.trim()}
      actions={
        j.status === "FAILED" ? (
          <Can permission="job:retry">
            <button type="button" onClick={() => retry.mutate()} disabled={retry.isPending}>
              Retry
            </button>
          </Can>
        ) : null
      }
    >
      <p>
        <Link to="/jobs">Back to jobs</Link>
      </p>
      {retry.isError && <ProblemMessage error={retry.error} />}
      {retry.isSuccess && <p role="status">The job was queued again from its failed step.</p>}
      <dl className="details" aria-live="polite">
        <dt>Status</dt>
        <dd>
          <StatusBadge status={j.status} />
        </dd>
        <dt>Tenant</dt>
        <dd>{j.tenantId === undefined ? "—" : <Link to={`/tenants/${j.tenantId}`}>Open tenant</Link>}</dd>
        <dt>Attempts</dt>
        <dd>{j.attempts}</dd>
        <dt>Created</dt>
        <dd>
          <DateTime value={j.createdAt} />
        </dd>
        <dt>Started</dt>
        <dd>
          <DateTime value={j.startedAt} />
        </dd>
        <dt>Finished</dt>
        <dd>
          <DateTime value={j.finishedAt} />
        </dd>
        {j.lastError !== undefined && (
          <>
            <dt>Last error</dt>
            <dd>{j.lastError}</dd>
          </>
        )}
        {j.traceId !== undefined && (
          <>
            <dt>Trace id</dt>
            <dd>
              <code>{j.traceId}</code>
            </dd>
          </>
        )}
      </dl>
      <h2>Steps</h2>
      <table>
        <thead>
          <tr>
            <th scope="col">#</th>
            <th scope="col">Step</th>
            <th scope="col">Status</th>
            <th scope="col">Attempts</th>
            <th scope="col">Finished</th>
            <th scope="col">Error</th>
          </tr>
        </thead>
        <tbody>
          {(j.steps ?? []).map((s) => (
            <tr key={s.name}>
              <td>{s.position}</td>
              <td>{s.name}</td>
              <td>
                <StatusBadge status={s.status} />
              </td>
              <td>{s.attempts}</td>
              <td>
                <DateTime value={s.finishedAt} />
              </td>
              <td>{s.error ?? "—"}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </Page>
  );
}
