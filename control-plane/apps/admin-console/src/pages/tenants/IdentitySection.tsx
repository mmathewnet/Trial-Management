import { useState, type FormEvent } from "react";

import { useRepairIdentity, useResetCredentials, useTenantIdentity } from "../../api/tenants";
import { Can, useCan } from "../../app/session";
import { DateTime } from "../../components/DateTime";
import { Dialog } from "../../components/Dialog";
import { JobProgress } from "../../components/JobProgress";
import { ProblemMessage } from "../../components/ProblemMessage";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** The tenant's sign-in setup (spec 003 D12): realm and invite status; repair and password reset for Platform admins. */
export function IdentitySection({ tenantId, onJobFinished }: { tenantId: string; onJobFinished: () => void }) {
  const canRead = useCan("identity:read");
  const identity = useTenantIdentity(tenantId, canRead);
  const repair = useRepairIdentity(tenantId);
  const reset = useResetCredentials(tenantId);
  const [repairOpen, setRepairOpen] = useState(false);
  const [resetOpen, setResetOpen] = useState(false);
  const [userId, setUserId] = useState("");
  const [userIdError, setUserIdError] = useState<string | undefined>(undefined);
  const [repairJob, setRepairJob] = useState<string | undefined>(undefined);

  if (!canRead) return null;

  const startRepair = async () => {
    try {
      const job = await repair.mutateAsync();
      setRepairJob(job.id);
      setRepairOpen(false);
    } catch {
      // shown in the dialog
    }
  };

  const sendReset = async (event: FormEvent) => {
    event.preventDefault();
    if (!UUID.test(userId.trim())) {
      setUserIdError("A Keycloak user id: 36 characters, for example 3f2b8c1e-…");
      return;
    }
    setUserIdError(undefined);
    try {
      await reset.mutateAsync(userId.trim());
      setResetOpen(false);
      setUserId("");
    } catch {
      // shown in the dialog
    }
  };

  const status = identity.data;
  return (
    <section aria-labelledby="identity-heading">
      <h2 id="identity-heading">Sign-in</h2>
      {identity.isPending && <p role="status">Loading…</p>}
      {identity.isError && <ProblemMessage error={identity.error} />}
      {status !== undefined && (
        <dl className="details">
          <dt>Realm</dt>
          <dd>{status.realmStatus === "PRESENT" ? "Present" : "Missing"}</dd>
          <dt>Template version</dt>
          <dd>{status.templateVersion ?? "Not set up"}</dd>
          <dt>Invitation sent</dt>
          <dd>{status.inviteSentAt === undefined ? "No" : <DateTime value={status.inviteSentAt} />}</dd>
          <dt>First admin set up</dt>
          <dd>{status.firstAdminSetUp ? "Yes" : "No"}</dd>
        </dl>
      )}
      {repairJob !== undefined && <JobProgress jobId={repairJob} onFinished={onJobFinished} />}
      {reset.isSuccess && <p role="status">Password reset email sent.</p>}
      <Can permission="identity:manage">
        <div className="section-actions">
          <button type="button" className="button-secondary" onClick={() => setRepairOpen(true)}>
            Repair sign-in
          </button>
          <button type="button" className="button-secondary" onClick={() => { reset.reset(); setResetOpen(true); }}>
            Send password reset
          </button>
        </div>
      </Can>

      <Dialog title="Repair sign-in" open={repairOpen} onClose={() => { repair.reset(); setRepairOpen(false); }}>
        <p>Recreates or repairs the tenant's Keycloak realm and first admin, and resends the invitation if it was never used.</p>
        {repair.isError && <ProblemMessage error={repair.error} />}
        <div className="form-actions">
          <button type="button" onClick={startRepair} disabled={repair.isPending}>
            Repair
          </button>
          <button type="button" className="button-secondary" onClick={() => { repair.reset(); setRepairOpen(false); }}>
            Cancel
          </button>
        </div>
      </Dialog>

      <Dialog title="Send password reset" open={resetOpen} onClose={() => setResetOpen(false)}>
        <form noValidate onSubmit={sendReset} className="form">
          <div className="field">
            <label htmlFor="reset-user">Keycloak user id</label>
            <p id="reset-user-hint" className="hint">
              Find it in the tenant's realm in Keycloak, under Users.
            </p>
            <input
              id="reset-user"
              value={userId}
              autoComplete="off"
              aria-invalid={userIdError !== undefined}
              aria-describedby={userIdError !== undefined ? "reset-user-hint reset-user-error" : "reset-user-hint"}
              onChange={(e) => setUserId(e.target.value)}
            />
            {userIdError !== undefined && (
              <p id="reset-user-error" className="field-error">
                {userIdError}
              </p>
            )}
          </div>
          {reset.isError && <ProblemMessage error={reset.error} />}
          <div className="form-actions">
            <button type="submit" disabled={reset.isPending}>
              Send
            </button>
            <button type="button" className="button-secondary" onClick={() => setResetOpen(false)}>
              Cancel
            </button>
          </div>
        </form>
      </Dialog>
    </section>
  );
}
