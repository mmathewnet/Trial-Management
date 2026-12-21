/** A tenant or job status as text with a colour; the colour is never the only signal (WCAG 1.4.1). */
export function StatusBadge({ status }: { status: string | undefined }) {
  const value = status ?? "UNKNOWN";
  return <span className={`badge badge-${value.toLowerCase()}`}>{value}</span>;
}
