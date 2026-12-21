import { useSearchParams } from "react-router";

/**
 * Cursor paging in the URL (FR-010-8, TS-010-45): "after" is the current page's cursor, "trail" the cursors of the
 * pages before it, so Previous works and a page is a link.
 */
export function useCursorPaging() {
  const [params, setParams] = useSearchParams();
  const after = params.get("after") ?? "";
  const trail = (params.get("trail") ?? "").split(",").filter((c) => c !== "");

  const go = (cursor: string | undefined, newTrail: string[]) => {
    const next = new URLSearchParams(params);
    if (cursor) next.set("after", cursor);
    else next.delete("after");
    if (newTrail.length > 0) next.set("trail", newTrail.join(","));
    else next.delete("trail");
    setParams(next);
  };

  return {
    after,
    hasPrevious: after !== "",
    previous: () => go(trail.at(-1), trail.slice(0, -1)),
    next: (cursor: string) => go(cursor, after !== "" ? [...trail, after] : trail),
  };
}

export function CursorPager({ paging, nextCursor }: { paging: ReturnType<typeof useCursorPaging>; nextCursor: string | undefined }) {
  return (
    <nav aria-label="Pages" className="pager">
      {paging.hasPrevious && (
        <button type="button" className="button-secondary" onClick={paging.previous}>
          Previous page
        </button>
      )}
      {nextCursor && (
        <button type="button" className="button-secondary" onClick={() => paging.next(nextCursor)}>
          Next page
        </button>
      )}
    </nav>
  );
}

/** Sets or clears filter parameters and goes back to the first page. */
export function filterParams(values: Record<string, string>): URLSearchParams {
  const next = new URLSearchParams();
  for (const [name, value] of Object.entries(values)) {
    if (value.trim() !== "") next.set(name, value.trim());
  }
  return next;
}
