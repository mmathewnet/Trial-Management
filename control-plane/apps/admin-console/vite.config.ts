import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

// Local development (plan 010 D14): the dev server forwards /api and /auth to the BFF, so the browser sees one
// origin, as in production where the BFF serves the built console.
const bff = process.env["CP_BFF_DEV_URL"] ?? "http://localhost:3000";

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      "/api": bff,
      "/auth": bff,
    },
  },
  build: {
    outDir: "dist",
    sourcemap: false,
  },
  test: {
    environment: "node",
    include: ["src/**/*.test.ts", "src/**/*.test.tsx"],
  },
});
