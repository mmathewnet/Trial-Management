/** A timestamp in UTC, minutes precision, with the exact value for assistive technology. */
export function DateTime({ value }: { value: string | undefined }) {
  if (value === undefined) return <span>—</span>;
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return <span>—</span>;
  return <time dateTime={date.toISOString()}>{`${date.toISOString().slice(0, 16).replace("T", " ")} UTC`}</time>;
}
