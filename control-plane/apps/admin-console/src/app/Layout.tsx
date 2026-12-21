import { NavLink, Outlet } from "react-router";

import { ProblemMessage } from "../components/ProblemMessage";
import { MeProvider, useMeQuery } from "./session";

const NAVIGATION = [
  { to: "/tenants", label: "Tenants" },
  { to: "/jobs", label: "Jobs" },
  { to: "/migrations", label: "Migrations" },
  { to: "/operator", label: "Operator" },
];

/** The signed-in frame: skip link, header with navigation and sign-out, main content (landmarks for WCAG 1.3.1). */
export function Layout() {
  const me = useMeQuery();
  return (
    <>
      <a className="skip-link" href="#main">
        Skip to content
      </a>
      <header className="app-header">
        <p className="app-name">Platform Admin Console</p>
        <nav aria-label="Main">
          <ul>
            {NAVIGATION.map((item) => (
              <li key={item.to}>
                <NavLink to={item.to}>{item.label}</NavLink>
              </li>
            ))}
          </ul>
        </nav>
        {me.data !== undefined && (
          <div className="app-user">
            <span>{me.data.name ?? me.data.clientId ?? "Signed in"}</span>
            {/* A form POST: the browser sends Origin, which the BFF checks (CSRF, plan D12). */}
            <form method="post" action="/auth/logout">
              <button type="submit" className="button-secondary">
                Sign out
              </button>
            </form>
          </div>
        )}
      </header>
      <main id="main" className="app-main">
        {me.isPending && <p role="status">Loading…</p>}
        {me.isError && <ProblemMessage error={me.error} />}
        {me.data !== undefined && (
          <MeProvider me={me.data}>
            <Outlet />
          </MeProvider>
        )}
      </main>
    </>
  );
}
