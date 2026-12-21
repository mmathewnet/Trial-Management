import { useState, type FormEvent } from "react";

import { ApiError } from "../../api/problem";
import { useChangeStatus } from "../../api/tenants";
import { Dialog } from "../../components/Dialog";
import { ProblemMessage } from "../../components/ProblemMessage";

const TEXT = {
  suspend: { title: "Suspend tenant", button: "Suspend", help: "The tenant's users can still sign in and read their data, but cannot change it." },
  reactivate: { title: "Reactivate tenant", button: "Reactivate", help: "The tenant's users can change their data again." },
};

/**
 * Suspend or reactivate with a reason (plan D11). Sends the detail's ETag as If-Match (plan D8); a 412 means someone
 * changed the tenant meanwhile: the page reloads it and asks to check again (TS-010-42).
 */
export function StatusChangeDialog({ tenantId, action, etag, open, onClose }: {
  tenantId: string; action: "suspend" | "reactivate"; etag: string | undefined; open: boolean; onClose: () => void;
}) {
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | undefined>(undefined);
  const change = useChangeStatus(tenantId);
  const text = TEXT[action];

  const close = () => {
    setReason("");
    setError(undefined);
    change.reset();
    onClose();
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (reason.trim() === "" || reason.length > 500) {
      setError("Give a reason, at most 500 characters.");
      return;
    }
    setError(undefined);
    try {
      await change.mutateAsync({ action, reason: reason.trim(), etag });
      close();
    } catch {
      // shown below from change.error
    }
  };

  const stale = change.error instanceof ApiError && change.error.status === 412;
  return (
    <Dialog title={text.title} open={open} onClose={close}>
      <form noValidate onSubmit={submit} className="form">
        <p>{text.help}</p>
        <div className="field">
          <label htmlFor="status-reason">Reason</label>
          <textarea
            id="status-reason"
            value={reason}
            maxLength={500}
            rows={3}
            required
            aria-invalid={error !== undefined}
            aria-describedby={error !== undefined ? "status-reason-error" : undefined}
            onChange={(e) => setReason(e.target.value)}
          />
          {error !== undefined && (
            <p id="status-reason-error" className="field-error">
              {error}
            </p>
          )}
        </div>
        {stale && (
          <ProblemMessage problem={{ title: "Changed by someone else", detail: "This tenant was changed after you opened it. It has been reloaded: check its status and try again." }} />
        )}
        {change.isError && !stale && <ProblemMessage error={change.error} />}
        <div className="form-actions">
          <button type="submit" className={action === "suspend" ? "button-danger" : ""} disabled={change.isPending}>
            {text.button}
          </button>
          <button type="button" className="button-secondary" onClick={close}>
            Cancel
          </button>
        </div>
      </form>
    </Dialog>
  );
}
