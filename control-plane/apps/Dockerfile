# syntax=docker/dockerfile:1
# Platform Admin Console image (spec 010 plan D14): the BFF serving the built console. Build from apps/:
#   docker build -t cip/admin-console:dev .
# Configuration only from the environment at run time (CP_BFF_*, CP_API_URL); nothing secret in the image.

# Node 26 LTS on Alpine, pinned by digest for reproducible builds (update both together).
ARG NODE_IMAGE=node:26-alpine@sha256:5f34ae846dc28d3666d2929d94301a3cf79ca946c36f467525ee869dfb171e33

FROM ${NODE_IMAGE} AS build
WORKDIR /src
COPY package.json package-lock.json tsconfig.base.json ./
COPY admin-console/package.json admin-console/
COPY admin-bff/package.json admin-bff/
RUN npm ci --ignore-scripts --no-audit --no-fund
COPY admin-console admin-console
COPY admin-bff admin-bff
RUN npm run build --workspaces

FROM ${NODE_IMAGE}
ENV NODE_ENV=production \
    PORT=3000 \
    CP_BFF_STATIC_DIR=/app/console
WORKDIR /app
COPY package.json package-lock.json ./
COPY admin-console/package.json admin-console/
COPY admin-bff/package.json admin-bff/
# Only the BFF's runtime dependencies: no build tools, no test tools, no console sources.
RUN npm ci --omit=dev --ignore-scripts --no-audit --no-fund -w @cp/admin-bff \
    && npm cache clean --force
COPY --from=build /src/admin-bff/dist admin-bff/dist
COPY --from=build /src/admin-console/dist console
USER node
EXPOSE 3000
HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://127.0.0.1:3000/healthz >/dev/null || exit 1
CMD ["node", "admin-bff/dist/main.js"]
