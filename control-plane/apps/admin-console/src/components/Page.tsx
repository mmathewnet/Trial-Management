import { useEffect, useRef, type ReactNode } from "react";

/**
 * Whether a page has been shown before. On the first page of a visit focus stays at the top, so the skip link is the
 * first Tab stop; after an in-app navigation focus moves to the new page's heading (WCAG 2.4.3).
 */
let firstPage = true;

/** For tests: start as a fresh visit. */
export function resetFocusOnNavigation(): void {
  firstPage = true;
}

/**
 * A page's heading and title (WCAG 2.4.2): sets the document title; after an in-app navigation moves focus to the
 * heading, so screen-reader and keyboard users land on the new content.
 */
export function Page({ title, children, actions }: { title: string; children: ReactNode; actions?: ReactNode }) {
  const heading = useRef<HTMLHeadingElement>(null);
  const section = useRef<HTMLElement>(null);
  useEffect(() => {
    document.title = `${title} · Platform Admin Console`;
    if (firstPage) {
      firstPage = false;
    } else if (!(section.current?.contains(document.activeElement) ?? false)) {
      // Never take focus from a field the user is already in (found by the smoke test: input typed right after
      // navigating was lost when focus moved to the heading).
      heading.current?.focus();
    }
  }, [title]);
  return (
    <section ref={section} aria-labelledby="page-heading">
      <div className="page-header">
        <h1 id="page-heading" ref={heading} tabIndex={-1}>
          {title}
        </h1>
        {actions !== undefined && <div className="page-actions">{actions}</div>}
      </div>
      {children}
    </section>
  );
}
