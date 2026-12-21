import { useRef, useState, type FormEvent } from "react";
import { Link, useNavigate } from "react-router";

import { ApiError } from "../../api/problem";
import { useCreateTenant, type CreateTenantRequest } from "../../api/tenants";
import { useCan } from "../../app/session";
import { Page } from "../../components/Page";
import { ProblemMessage } from "../../components/ProblemMessage";

/** Plans configured in the API by default (cp.tenants.plan-codes); the API checks the value. */
const SUGGESTED_PLANS = ["starter", "growth", "enterprise"];
const SLUG = /^[a-z][a-z0-9-]{2,30}$/;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

type Field = keyof CreateTenantRequest;
type Errors = Partial<Record<Field, string>>;

/** Client-side checks mirror the API's rules (spec 001); they never replace them (TS-010-41). */
export function validate(values: CreateTenantRequest): Errors {
  const errors: Errors = {};
  if (!SLUG.test(values.slug) || values.slug.includes("--") || values.slug.endsWith("-")) {
    errors.slug = "3 to 31 characters: lowercase letters, digits and single hyphens, starting with a letter, not ending with a hyphen.";
  }
  if (values.displayName.trim() === "" || values.displayName.length > 200) {
    errors.displayName = "Required, at most 200 characters.";
  }
  if (values.planCode.trim() === "") {
    errors.planCode = "Required.";
  }
  if (!EMAIL.test(values.firstAdminEmail) || values.firstAdminEmail.length > 320) {
    errors.firstAdminEmail = "A valid email address.";
  }
  return errors;
}

/**
 * Create tenant (plan D11). One Idempotency-Key per submission; a retry of the same values after a network failure
 * or a server error reuses it, so the API never creates the tenant twice (FR-010-8, TS-010-41).
 */
export function CreateTenantPage() {
  const allowed = useCan("tenant:create");
  const navigate = useNavigate();
  const create = useCreateTenant();
  const [values, setValues] = useState<CreateTenantRequest>({ slug: "", displayName: "", planCode: "growth", firstAdminEmail: "" });
  const [errors, setErrors] = useState<Errors>({});
  const lastAttempt = useRef<{ values: string; key: string; retryable: boolean } | undefined>(undefined);

  if (!allowed) {
    return (
      <Page title="Create tenant">
        <p>You do not have permission to create tenants.</p>
      </Page>
    );
  }

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const found = validate(values);
    setErrors(found);
    if (Object.keys(found).length > 0) {
      document.getElementById(`field-${Object.keys(found)[0]}`)?.focus();
      return;
    }
    const serialized = JSON.stringify(values);
    const previous = lastAttempt.current;
    const key = previous !== undefined && previous.retryable && previous.values === serialized ? previous.key : crypto.randomUUID();
    lastAttempt.current = { values: serialized, key, retryable: false };
    try {
      const created = await create.mutateAsync({ body: values, idempotencyKey: key });
      navigate(`/tenants/${created.tenantId}`, { state: { jobId: created.jobId } });
    } catch (error) {
      const retryable = !(error instanceof ApiError) || error.status >= 500;
      lastAttempt.current = { values: serialized, key, retryable };
      if (error instanceof ApiError && error.problem?.errors !== undefined) {
        const fromApi: Errors = {};
        for (const e of error.problem.errors) {
          if (e.field !== undefined && e.field in values) fromApi[e.field as Field] = e.message ?? "Not valid.";
        }
        setErrors(fromApi);
      }
    }
  };

  const field = (name: Field, label: string, input: { type?: string; list?: string; autoComplete?: string; hint?: string }) => (
    <div className="field">
      <label htmlFor={`field-${name}`}>{label}</label>
      {input.hint !== undefined && (
        <p id={`hint-${name}`} className="hint">
          {input.hint}
        </p>
      )}
      <input
        id={`field-${name}`}
        name={name}
        type={input.type ?? "text"}
        value={values[name]}
        required
        aria-invalid={errors[name] !== undefined}
        aria-describedby={[input.hint !== undefined ? `hint-${name}` : "", errors[name] !== undefined ? `error-${name}` : ""].filter((s) => s !== "").join(" ") || undefined}
        {...(input.list === undefined ? {} : { list: input.list })}
        {...(input.autoComplete === undefined ? {} : { autoComplete: input.autoComplete })}
        onChange={(e) => { const value = e.target.value; setValues((current) => ({ ...current, [name]: value })); }}
      />
      {errors[name] !== undefined && (
        <p id={`error-${name}`} className="field-error">
          {errors[name]}
        </p>
      )}
    </div>
  );

  const fieldProblem = create.error instanceof ApiError && create.error.problem?.errors !== undefined;
  return (
    <Page title="Create tenant">
      <form noValidate onSubmit={submit} className="form" aria-describedby="create-help">
        <p id="create-help">The tenant is provisioned in the background; its first admin receives an invitation by email.</p>
        {field("slug", "Slug", { hint: "Permanent: also the subdomain. Lowercase letters, digits and hyphens.", autoComplete: "off" })}
        {field("displayName", "Name", { autoComplete: "organization" })}
        {field("planCode", "Plan", { list: "plans", autoComplete: "off" })}
        <datalist id="plans">
          {SUGGESTED_PLANS.map((p) => (
            <option key={p} value={p} />
          ))}
        </datalist>
        {field("firstAdminEmail", "First admin's email", { type: "email", autoComplete: "email" })}
        {create.isError && !fieldProblem && <ProblemMessage error={create.error} />}
        <div className="form-actions">
          <button type="submit" disabled={create.isPending}>
            {create.isPending ? "Creating…" : "Create tenant"}
          </button>
          <Link to="/tenants">Cancel</Link>
        </div>
      </form>
    </Page>
  );
}
