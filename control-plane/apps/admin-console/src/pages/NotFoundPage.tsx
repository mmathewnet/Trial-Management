import { Link } from "react-router";

import { Page } from "../components/Page";

export function NotFoundPage() {
  return (
    <Page title="Page not found">
      <p>There is no page at this address.</p>
      <p>
        <Link to="/tenants">Go to tenants</Link>
      </p>
    </Page>
  );
}
