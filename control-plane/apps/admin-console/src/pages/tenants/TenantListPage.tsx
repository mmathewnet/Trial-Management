import { useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router";

import { TENANT_STATUSES, useTenantList } from "../../api/tenants";
import { Can } from "../../app/session";
import { CursorPager, filterParams, useCursorPaging } from "../../components/CursorPager";
import { DateTime } from "../../components/DateTime";
import { Page } from "../../components/Page";
import { ProblemMessage } from "../../components/ProblemMessage";
import { StatusBadge } from "../../components/StatusBadge";

/**
 * Tenant list (plan D11, TS-010-45): search and status filter live in the URL, so a filtered list is a link; cursor
 * paging as in useCursorPaging.
 */
export function TenantListPage() {
  const [params, setParams] = useSearchParams();
  const query = params.get("q") ?? "";
  const status = params.get("status") ?? "";
  const paging = useCursorPaging();
  const [draft, setDraft] = useState({ query, status });
  const list = useTenantList({ query, status, after: paging.after });

  const search = (event: FormEvent) => {
    event.preventDefault();
    setParams(filterParams({ q: draft.query, status: draft.status }));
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
          <input type="search" value={draft.query} maxLength={100} onChange={(e) => { const value = e.target.value; setDraft((current) => ({ ...current, query: value })); }} />
        </label>
        <label>
          Status
          <select value={draft.status} onChange={(e) => { const value = e.target.value; setDraft((current) => ({ ...current, status: value })); }}>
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
      <CursorPager paging={paging} nextCursor={nextCursor} />
    </Page>
  );
}
