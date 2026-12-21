import { useState, type FormEvent } from "react";
import { Link, useNavigate, useSearchParams } from "react-router";

import { MIGRATION_STATUSES, useMigrationStatus, useStartWave } from "../../api/operations";
import { Can } from "../../app/session";
import { CursorPager, filterParams, useCursorPaging } from "../../components/CursorPager";
import { DateTime } from "../../components/DateTime";
import { Dialog } from "../../components/Dialog";
import { Page } from "../../components/Page";
import { ProblemMessage } from "../../components/ProblemMessage";
import { StatusBadge } from "../../components/StatusBadge";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * Tenant schema versions (spec 002): tenants per version, a filtered page of tenants, starting a wave. There is no
 * wave list in v1 (decided 21 Dec 2026): a wave is opened right after starting it, or by its id.
 */
export function MigrationStatusPage() {
  const [params, setParams] = useSearchParams();
  const version = params.get("version") ?? "";
  const status = params.get("status") ?? "";
  const paging = useCursorPaging();
  const [draft, setDraft] = useState({ version, status });
  const migrations = useMigrationStatus({ version, status, after: paging.after });
  const [startOpen, setStartOpen] = useState(false);
  const navigate = useNavigate();
  const [waveId, setWaveId] = useState("");
  const [waveIdError, setWaveIdError] = useState<string | undefined>(undefined);

  const filter = (event: FormEvent) => {
    event.preventDefault();
    setParams(filterParams(draft));
  };

  const openWave = (event: FormEvent) => {
    event.preventDefault();
    if (!UUID.test(waveId.trim())) {
      setWaveIdError("A wave id: 36 characters, as shown when the wave was started.");
      return;
    }
    navigate(`/migrations/waves/${waveId.trim()}`);
  };

  const data = migrations.data;
  const counts = Object.entries(data?.counts ?? {}).sort(([a], [b]) => Number(b) - Number(a));
  return (
    <Page
      title="Migrations"
      actions={
        <Can permission="migration:write">
          <button type="button" onClick={() => setStartOpen(true)} disabled={data === undefined}>
            Start wave
          </button>
        </Can>
      }
    >
      {migrations.isPending && <p role="status">Loading migration status…</p>}
      {migrations.isError && <ProblemMessage error={migrations.error} />}
      {data !== undefined && (
        <>
          <p>
            Latest tenant schema version: <strong>{data.latestVersion}</strong>
          </p>
          <table>
            <caption>Tenants per schema version</caption>
            <thead>
              <tr>
                <th scope="col">Version</th>
                <th scope="col">Tenants</th>
              </tr>
            </thead>
            <tbody>
              {counts.map(([v, n]) => (
                <tr key={v}>
                  <td>{v}</td>
                  <td>{n}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      )}

      <form className="filters" onSubmit={openWave}>
        <div className="field">
          <label htmlFor="wave-id">Open a wave</label>
          <input
            id="wave-id"
            value={waveId}
            autoComplete="off"
            aria-invalid={waveIdError !== undefined}
            aria-describedby={waveIdError !== undefined ? "wave-id-error" : undefined}
            onChange={(e) => setWaveId(e.target.value)}
          />
          {waveIdError !== undefined && (
            <p id="wave-id-error" className="field-error">
              {waveIdError}
            </p>
          )}
        </div>
        <button type="submit" className="button-secondary">
          Open
        </button>
      </form>

      <h2>Tenants</h2>
      <form role="search" aria-label="Filter tenants by version" className="filters" onSubmit={filter}>
        <label>
          Version
          <input type="number" min={1} value={draft.version} onChange={(e) => { const value = e.target.value; setDraft((current) => ({ ...current, version: value })); }} />
        </label>
        <label>
          Status
          <select value={draft.status} onChange={(e) => { const value = e.target.value; setDraft((current) => ({ ...current, status: value })); }}>
            <option value="">Any</option>
            {MIGRATION_STATUSES.map((s) => (
              <option key={s} value={s}>
                {s}
              </option>
            ))}
          </select>
        </label>
        <button type="submit">Filter</button>
      </form>
      {data !== undefined && (data.items ?? []).length === 0 && <p role="status">No tenants match.</p>}
      {(data?.items ?? []).length > 0 && (
        <table>
          <caption className="visually-hidden">Tenants and their schema versions</caption>
          <thead>
            <tr>
              <th scope="col">Tenant</th>
              <th scope="col">Version</th>
              <th scope="col">Status</th>
              <th scope="col">Applied</th>
            </tr>
          </thead>
          <tbody>
            {(data?.items ?? []).map((item) => (
              <tr key={item.tenantId}>
                <td>
                  <Link to={`/tenants/${item.tenantId}`}>{item.slug}</Link>
                </td>
                <td>{item.version}</td>
                <td>
                  <StatusBadge status={item.status} />
                </td>
                <td>
                  <DateTime value={item.appliedAt} />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <CursorPager paging={paging} nextCursor={data?.page?.next} />
      {startOpen && data?.latestVersion !== undefined && (
        <StartWaveDialog latestVersion={data.latestVersion} onClose={() => setStartOpen(false)} />
      )}
    </Page>
  );
}

function StartWaveDialog({ latestVersion, onClose }: { latestVersion: number; onClose: () => void }) {
  const start = useStartWave();
  const navigate = useNavigate();
  const [values, setValues] = useState({ targetVersion: String(latestVersion), batchSize: "", parallelism: "" });
  const [error, setError] = useState<string | undefined>(undefined);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const target = Number(values.targetVersion);
    const batchSize = values.batchSize === "" ? undefined : Number(values.batchSize);
    const parallelism = values.parallelism === "" ? undefined : Number(values.parallelism);
    if (!Number.isInteger(target) || target < 1 || [batchSize, parallelism].some((n) => n !== undefined && (!Number.isInteger(n) || n < 1))) {
      setError("Whole numbers of at least 1.");
      return;
    }
    setError(undefined);
    try {
      const wave = await start.mutateAsync({
        targetVersion: target,
        ...(batchSize === undefined ? {} : { batchSize }),
        ...(parallelism === undefined ? {} : { parallelism }),
      });
      navigate(`/migrations/waves/${wave.id}`);
    } catch {
      // shown below
    }
  };

  const number = (name: keyof typeof values, label: string, hint?: string) => (
    <div className="field">
      <label htmlFor={`wave-${name}`}>{label}</label>
      {hint !== undefined && (
        <p id={`wave-${name}-hint`} className="hint">
          {hint}
        </p>
      )}
      <input
        id={`wave-${name}`}
        type="number"
        min={1}
        value={values[name]}
        {...(hint === undefined ? {} : { "aria-describedby": `wave-${name}-hint` })}
        onChange={(e) => { const value = e.target.value; setValues((current) => ({ ...current, [name]: value })); }}
      />
    </div>
  );

  return (
    <Dialog title="Start migration wave" open onClose={onClose}>
      <form noValidate onSubmit={submit} className="form">
        <p>Migrates every live tenant to the target version: a canary first, then batches. A wave pauses itself if too many tenants fail.</p>
        {number("targetVersion", "Target version")}
        {number("batchSize", "Batch size", "Optional; the service default if empty.")}
        {number("parallelism", "Parallelism", "Optional; the service default if empty.")}
        {error !== undefined && <p className="field-error">{error}</p>}
        {start.isError && <ProblemMessage error={start.error} />}
        <div className="form-actions">
          <button type="submit" disabled={start.isPending}>
            Start
          </button>
          <button type="button" className="button-secondary" onClick={onClose}>
            Cancel
          </button>
        </div>
      </form>
    </Dialog>
  );
}
