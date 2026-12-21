import createClient from "openapi-fetch";

import type { paths } from "./schema";

/**
 * The only way the console calls the control-plane API (spec 010 plan D2, AC-010-2): typed from openapi.yaml, so a
 * path, parameter or field the API does not document fails the type check. Requests go to the console's own origin
 * (the BFF), which adds the operator's token; the browser never holds a token.
 */
export const api = createClient<paths>({ baseUrl: "", credentials: "same-origin" });
