import { useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router";

import { TENANT_STATUSES, useTenantList } from "../../api/tenants";
import { Can } from "../../app/session";
import { DateTime } from "../../components/DateTime";
import { Page } from "../../components/Page";
import { ProblemMessage } from "../../components/ProblemMessage";
import { StatusBadge } from "../../components/StatusBadge";

/**
 * Tenant list (plan D11, TS-010-45): search and status filter live in the URL, so a filtered list is a link; cursor
 * paging keeps the cursors of earlier pages in the URL ("trail") to go back.
 */
export function TenantListPage() {
  const [params, setParams] = useSearchParams();
  const query = params.get("q") ?? "";
  const status = params.get("status") ?? "";
  const after = params.get("after") ?? "";
  const trail = (params.get("trail") ?? "").split(",").filter((c) => c !== "");
  const [draft, setDraft] = useState({ query, status });
  const list = useTenantList({ query, status, after });

  const search = (event: FormEvent) => {
    event.preventDefault();
    const next = new URLSearchParams();
    if (draft.query.trim() !== "") next.set("q", draft.query.trim());
    if (draft.status !== "") next.set("status", draft.status);
    setParams(next);
  };

  const page = (cursor: string | undefined, newTrail: string[]) => {
    const next = new URLSearchParams(params);
    if (cursor) next.set("after", cursor);
    else next.delete("after");
    if (newTrail.length > 0) next.set("trail", newTrail.join(","));
    else next.delete("trail");
    setParams(next);
  };

  const items = list.data?.items ?? [];
  const nextCursor = list.data?.page?.next;

  return (
    <Page
      title="Tenants"
      actions={
        <Can permission="tenant:create">
          <Link className="button" to="/tenants/new">
            Create tenant
          </Link>
        </Can>
      }
    >
      <form role="search" aria-label="Find tenants" className="filters" onSubmit={search}>
        <label>
          Name or slug
          <input type="search" value={draft.query} maxLength={100} onChange={(e) => setDraft({ ...draft, query: e.target.value })} />
        </label>
        <label>
          Status
          <select value={draft.status} onChange={(e) => setDraft({ ...draft, status: e.target.value })}>
            <option value="">Any</option>
            {TENANT_STATUSES.map((s) => (
              <option key={s} value={s}>
                {s}
              </option>
            ))}
          </select>
        </label>
        <button type="submit">Search</button>
      </form>

      {list.isPending && <p role="status">Loading tenants…</p>}
      {list.isError && <ProblemMessage error={list.error} />}
      {list.isSuccess && items.length === 0 && <p role="status">No tenants match.</p>}
      {items.length > 0 && (
        <table>
          <caption className="visually-hidden">Tenants</caption>
          <thead>
            <tr>
              <th scope="col">Name</th>
              <th scope="col">Slug</th>
              <th scope="col">Plan</th>
              <th scope="col">Status</th>
              <th scope="col">Created</th>
            </tr>
          </thead>
          <tbody>
            {items.map((t) => (
              <tr key={t.id}>
                <td>
                  <Link to={`/tenants/${t.id}`}>{t.displayName}</Link>
                </td>
                <td>
                  <code>{t.slug}</code>
                </td>
                <td>{t.planCode}</td>
                <td>
                  <StatusBadge status={t.status} />
                </td>
                <td>
                  <DateTime value={t.createdAt} />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <nav aria-label="Pages" className="pager">
        {trail.length > 0 || after !== "" ? (
          <button type="button" className="button-secondary" onClick={() => page(trail.at(-1), trail.slice(0, -1))}>
            Previous page
          </button>
        ) : null}
        {nextCursor ? (
          <button type="button" className="button-secondary" onClick={() => page(nextCursor, after !== "" ? [...trail, after] : trail)}>
            Next page
          </button>
        ) : null}
      </nav>
    </Page>
  );
}
