import { configFromEnv } from "./config.js";
import { buildServer } from "./server.js";

// Entry point: configuration from the environment (plan D14), listen on PORT (3000 by default).
const config = configFromEnv();
const app = await buildServer(config);
await app.listen({ port: config.port, host: "0.0.0.0" });
