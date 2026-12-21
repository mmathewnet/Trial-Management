import { useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router";

import { JOB_STATUSES, JOB_TYPES, useJobList } from "../../api/operations";
import { CursorPager, filterParams, useCursorPaging } from "../../components/CursorPager";
import { DateTime } from "../../components/DateTime";
import { Page } from "../../components/Page";
import { ProblemMessage } from "../../components/ProblemMessage";
import { StatusBadge } from "../../components/StatusBadge";

/** All jobs, newest first, filtered by type and status (plan D7, D11). */
export function JobListPage() {
  const [params, setParams] = useSearchParams();
  const type = params.get("type") ?? "";
  const status = params.get("status") ?? "";
  const paging = useCursorPaging();
  const [draft, setDraft] = useState({ type, status });
  const jobs = useJobList({ type, status, after: paging.after });

  const filter = (event: FormEvent) => {
    event.preventDefault();
    setParams(filterParams(draft));
  };

  const items = jobs.data?.items ?? [];
  return (
    <Page title="Jobs">
      <form role="search" aria-label="Filter jobs" className="filters" onSubmit={filter}>
        <label>
          Type
          <select value={draft.type} onChange={(e) => { const value = e.target.value; setDraft((current) => ({ ...current, type: value })); }}>
            <option value="">Any</option>
            {JOB_TYPES.map((t) => (
              <option key={t} value={t}>
                {t}
              </option>
            ))}
          </select>
        </label>
        <label>
          Status
          <select value={draft.status} onChange={(e) => { const value = e.target.value; setDraft((current) => ({ ...current, status: value })); }}>
            <option value="">Any</option>
            {JOB_STATUSES.map((s) => (
              <option key={s} value={s}>
                {s}
              </option>
            ))}
          </select>
        </label>
        <button type="submit">Filter</button>
      </form>
      {jobs.isPending && <p role="status">Loading jobs…</p>}
      {jobs.isError && <ProblemMessage error={jobs.error} />}
      {jobs.isSuccess && items.length === 0 && <p role="status">No jobs match.</p>}
      {items.length > 0 && (
        <table>
          <caption className="visually-hidden">Jobs</caption>
          <thead>
            <tr>
              <th scope="col">Job</th>
              <th scope="col">Status</th>
              <th scope="col">Tenant</th>
              <th scope="col">Attempts</th>
              <th scope="col">Created</th>
              <th scope="col">Finished</th>
            </tr>
          </thead>
          <tbody>
            {items.map((j) => (
              <tr key={j.id}>
                <td>
                  <Link to={`/jobs/${j.id}`}>{j.type}</Link>
                </td>
                <td>
                  <StatusBadge status={j.status} />
                </td>
                <td>{j.tenantId === undefined ? "—" : <Link to={`/tenants/${j.tenantId}`}>Open tenant</Link>}</td>
                <td>{j.attempts}</td>
                <td>
                  <DateTime value={j.createdAt} />
                </td>
                <td>
                  <DateTime value={j.finishedAt} />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <CursorPager paging={paging} nextCursor={jobs.data?.page?.next} />
    </Page>
  );
}
