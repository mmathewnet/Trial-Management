import { useCallback, useState } from "react";
import { Link, useLocation, useParams } from "react-router";

import { FINISHED_JOB, useRefreshTenant, useTenant, useTenantHistory, useTenantJobs } from "../../api/tenants";
import { Can } from "../../app/session";
import { DateTime } from "../../components/DateTime";
import { JobProgress } from "../../components/JobProgress";
import { Page } from "../../components/Page";
import { ProblemMessage } from "../../components/ProblemMessage";
import { StatusBadge } from "../../components/StatusBadge";
import { IdentitySection } from "./IdentitySection";
import { StatusChangeDialog } from "./StatusChangeDialog";

/** Tenant detail (plan D11): status and actions, the running job, sign-in, history and jobs. */
export function TenantDetailPage() {
  const { id = "" } = useParams();
  const location = useLocation();
  const startedJob = (location.state as { jobId?: string } | null)?.jobId;
  const tenant = useTenant(id);
  const history = useTenantHistory(id);
  const jobs = useTenantJobs(id);
  const refresh = useRefreshTenant(id);
  const [dialog, setDialog] = useState<"suspend" | "reactivate" | undefined>(undefined);
  const onJobFinished = useCallback(() => void refresh(), [refresh]);

  if (tenant.isPending) {
    return (
      <Page title="Tenant">
        <p role="status">Loading tenant…</p>
      </Page>
    );
  }
  if (tenant.isError) {
    return (
      <Page title="Tenant">
        <ProblemMessage error={tenant.error} />
        <p>
          <Link to="/tenants">Back to tenants</Link>
        </p>
      </Page>
    );
  }

  const t = tenant.data.tenant;
  const runningJob = t.currentJob !== undefined && !FINISHED_JOB.has(t.currentJob.status ?? "") ? t.currentJob.id : undefined;
  const jobToWatch = runningJob ?? startedJob;

  return (
    <Page
      title={t.displayName ?? "Tenant"}
      actions={
        <>
          {t.status === "ACTIVE" && (
            <Can permission="tenant:suspend">
              <button type="button" className="button-danger" onClick={() => setDialog("suspend")}>
                Suspend
              </button>
            </Can>
          )}
          {t.status === "SUSPENDED" && (
            <Can permission="tenant:reactivate">
              <button type="button" onClick={() => setDialog("reactivate")}>
                Reactivate
              </button>
            </Can>
          )}
        </>
      }
    >
      <p>
        <Link to="/tenants">Back to tenants</Link>
      </p>
      <dl className="details">
        <dt>Status</dt>
        <dd>
          <StatusBadge status={t.status} />
        </dd>
        <dt>Slug</dt>
        <dd>
          <code>{t.slug}</code>
        </dd>
        <dt>Subdomain</dt>
        <dd>{t.subdomain}</dd>
        <dt>Plan</dt>
        <dd>{t.planCode}</dd>
        <dt>First admin</dt>
        <dd>{t.firstAdminEmail}</dd>
        <dt>Created</dt>
        <dd>
          <DateTime value={t.createdAt} />
        </dd>
        <dt>Updated</dt>
        <dd>
          <DateTime value={t.updatedAt} />
        </dd>
      </dl>

      {jobToWatch !== undefined && (
        <section aria-labelledby="job-heading">
          <h2 id="job-heading">Current job</h2>
          <JobProgress key={jobToWatch} jobId={jobToWatch} onFinished={onJobFinished} />
        </section>
      )}

      <IdentitySection tenantId={id} onJobFinished={onJobFinished} />

      <section aria-labelledby="history-heading">
        <h2 id="history-heading">Status history</h2>
        {history.isError && <ProblemMessage error={history.error} />}
        {history.data?.items !== undefined && history.data.items.length > 0 ? (
          <table>
            <thead>
              <tr>
                <th scope="col">When</th>
                <th scope="col">From</th>
                <th scope="col">To</th>
                <th scope="col">Reason</th>
                <th scope="col">By</th>
              </tr>
            </thead>
            <tbody>
              {history.data.items.map((h, i) => (
                <tr key={`${h.at}-${i}`}>
                  <td>
                    <DateTime value={h.at} />
                  </td>
                  <td>{h.fromStatus ?? "—"}</td>
                  <td>{h.toStatus}</td>
                  <td>{h.reason ?? "—"}</td>
                  <td>{h.actor}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : (
          history.isSuccess && <p>No status changes yet.</p>
        )}
      </section>

      <section aria-labelledby="jobs-heading">
        <h2 id="jobs-heading">Jobs</h2>
        {jobs.isError && <ProblemMessage error={jobs.error} />}
        {jobs.data?.items !== undefined && jobs.data.items.length > 0 ? (
          <table>
            <thead>
              <tr>
                <th scope="col">Job</th>
                <th scope="col">Status</th>
                <th scope="col">Created</th>
                <th scope="col">Finished</th>
              </tr>
            </thead>
            <tbody>
              {jobs.data.items.map((j) => (
                <tr key={j.id}>
                  <td>
                    <Link to={`/jobs/${j.id}`}>{j.type}</Link>
                  </td>
                  <td>
                    <StatusBadge status={j.status} />
                  </td>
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
        ) : (
          jobs.isSuccess && <p>No jobs.</p>
        )}
      </section>

      {dialog !== undefined && (
        <StatusChangeDialog tenantId={id} action={dialog} etag={tenant.data.etag} open onClose={() => setDialog(undefined)} />
      )}
    </Page>
  );
}
