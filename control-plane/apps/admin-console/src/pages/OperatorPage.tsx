import { useMe } from "../app/session";
import { Page } from "../components/Page";

/**
 * The signed-in operator (spec 010 plan D9): name, roles, permissions. Operators are managed in Keycloak, not here;
 * the BFF sends these links to the right Keycloak pages.
 */
export function OperatorPage() {
  const me = useMe();
  return (
    <Page title="Operator">
      <dl className="details">
        <dt>Name</dt>
        <dd>{me.name ?? me.clientId ?? "Unknown"}</dd>
        <dt>Roles</dt>
        <dd>{(me.roles ?? []).length === 0 ? "None" : (me.roles ?? []).join(", ")}</dd>
      </dl>
      <h2>Permissions</h2>
      <ul className="tags" aria-label="Permissions">
        {(me.permissions ?? []).map((permission) => (
          <li key={permission}>
            <code>{permission}</code>
          </li>
        ))}
      </ul>
      <h2>Your account</h2>
      <ul>
        <li>
          <a href="/auth/account">Change your password or one-time-code device</a> (Keycloak account page)
        </li>
        <li>
          <a href="/auth/keycloak-admin">Manage operators</a> (Keycloak administration, for Keycloak administrators)
        </li>
      </ul>
    </Page>
  );
}
