import { Link, useParams } from "react-router";

import { useWave, useWaveAction } from "../../api/operations";
import { Can } from "../../app/session";
import { DateTime } from "../../components/DateTime";
import { Page } from "../../components/Page";
import { ProblemMessage } from "../../components/ProblemMessage";
import { StatusBadge } from "../../components/StatusBadge";

/** A migration wave and its batches, refreshed while it runs; pause and resume (spec 002). */
export function WaveDetailPage() {
  const { id = "" } = useParams();
  const wave = useWave(id);
  const action = useWaveAction(id);

  if (wave.isPending) {
    return (
      <Page title="Migration wave">
        <p role="status">Loading wave…</p>
      </Page>
    );
  }
  if (wave.isError) {
    return (
      <Page title="Migration wave">
        <ProblemMessage error={wave.error} />
        <p>
          <Link to="/migrations">Back to migrations</Link>
        </p>
      </Page>
    );
  }

  const w = wave.data;
  return (
    <Page
      title={`Migration wave to version ${w.targetVersion ?? "?"}`}
      actions={
        <Can permission="migration:write">
          {w.status === "RUNNING" && (
            <button type="button" className="button-secondary" onClick={() => action.mutate("pause")} disabled={action.isPending}>
              Pause
            </button>
          )}
          {w.status === "PAUSED" && (
            <button type="button" onClick={() => action.mutate("resume")} disabled={action.isPending}>
              Resume
            </button>
          )}
        </Can>
      }
    >
      <p>
        <Link to="/migrations">Back to migrations</Link>
      </p>
      {action.isError && <ProblemMessage error={action.error} />}
      <dl className="details" aria-live="polite">
        <dt>Status</dt>
        <dd>
          <StatusBadge status={w.status} />
        </dd>
        {w.pauseReason !== undefined && (
          <>
            <dt>Paused because</dt>
            <dd>{w.pauseReason}</dd>
          </>
        )}
        <dt>Wave id</dt>
        <dd>
          <code>{w.id}</code>
        </dd>
        <dt>Batch size</dt>
        <dd>{w.batchSize}</dd>
        <dt>Parallelism</dt>
        <dd>{w.parallelism}</dd>
        <dt>Started by</dt>
        <dd>{w.createdBy}</dd>
        <dt>Started</dt>
        <dd>
          <DateTime value={w.createdAt} />
        </dd>
        <dt>Finished</dt>
        <dd>
          <DateTime value={w.finishedAt} />
        </dd>
      </dl>
      <table>
        <caption>Batches (batch 0 is the canary)</caption>
        <thead>
          <tr>
            <th scope="col">Batch</th>
            <th scope="col">Tenants</th>
            <th scope="col">Succeeded</th>
            <th scope="col">Failed</th>
            <th scope="col">Running</th>
            <th scope="col">Pending</th>
          </tr>
        </thead>
        <tbody>
          {(w.batches ?? []).map((b) => (
            <tr key={b.batch}>
              <td>{b.batch}</td>
              <td>{b.total}</td>
              <td>{b.succeeded}</td>
              <td>{b.failed}</td>
              <td>{b.running}</td>
              <td>{b.pending}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </Page>
  );
}
