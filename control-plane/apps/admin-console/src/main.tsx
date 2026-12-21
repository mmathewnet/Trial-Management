import { StrictMode } from "react";
import { createRoot } from "react-dom/client";

// The console shell comes with task T06; this placeholder proves the build.
const root = document.getElementById("root");
if (root === null) {
  throw new Error("Missing #root element");
}
createRoot(root).render(
  <StrictMode>
    <main>
      <h1>Platform Admin Console</h1>
    </main>
  </StrictMode>,
);
