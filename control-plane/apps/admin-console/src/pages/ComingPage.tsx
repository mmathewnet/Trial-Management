import { Page } from "../components/Page";

/** Stand-in for the tenant, job and migration screens until tasks T07 and T08. */
export function ComingPage({ title }: { title: string }) {
  return (
    <Page title={title}>
      <p>This screen is not available yet.</p>
    </Page>
  );
}
