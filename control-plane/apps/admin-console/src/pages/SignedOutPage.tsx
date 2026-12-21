import { Page } from "../components/Page";

export function SignedOutPage() {
  return (
    <main id="main" className="app-main narrow">
      <Page title="Signed out">
        <p>You are signed out of the Platform Admin Console.</p>
        <p>
          <a className="button" href="/auth/login?returnTo=%2Ftenants">
            Sign in again
          </a>
        </p>
      </Page>
    </main>
  );
}
