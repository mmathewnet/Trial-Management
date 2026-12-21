// TypeScript types of the control-plane API, generated from the committed OpenAPI document (spec 010 plan D2).
//   node scripts/api-types.mjs write   regenerate admin-console/src/api/schema.d.ts
//   node scripts/api-types.mjs check   fail if the committed types differ from openapi.yaml (TS-010-02)
import { readFile, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import openapiTS, { astToString } from "openapi-typescript";

const spec = new URL("../../services/control-plane-api/openapi.yaml", import.meta.url);
const target = new URL("../admin-console/src/api/schema.d.ts", import.meta.url);
const banner =
  "// Generated from services/control-plane-api/openapi.yaml by apps/scripts/api-types.mjs. Do not edit:\n" +
  "// run `npm run generate:api` in apps/ after regenerating openapi.yaml.\n\n";

const mode = process.argv[2];
if (mode !== "write" && mode !== "check") {
  console.error("usage: node scripts/api-types.mjs write|check");
  process.exit(2);
}

const generated = banner + astToString(await openapiTS(spec)).replace(/\r\n/g, "\n");

if (mode === "write") {
  await writeFile(target, generated, "utf8");
  console.log(`API types written to ${fileURLToPath(target)}`);
} else {
  let committed = "";
  try {
    committed = (await readFile(target, "utf8")).replace(/\r\n/g, "\n");
  } catch {
    // missing file: reported below
  }
  if (committed !== generated) {
    console.error("TS-010-02: admin-console/src/api/schema.d.ts is not current with openapi.yaml. Run: npm run generate:api");
    process.exit(1);
  }
  console.log("TS-010-02: API types are current with openapi.yaml");
}
