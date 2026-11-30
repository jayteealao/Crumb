# Base image pinned by digest (node:22-alpine as of 2026-11-30) so a re-push of
# the floating tag cannot change what is built.
FROM node:22-alpine@sha256:1314fb30ec37592d5845e5a160d522c0e680972aa534549940b8d73bde88481a

WORKDIR /app

# itteco/iframely pinned by COMMIT, not tag (a tag can be moved): v26.09.17 is the
# annotated tag object fedf129f; it points at the commit below. The checkout is
# verified against the pin, and dependencies install from upstream's committed
# pnpm lockfile (--frozen-lockfile), with pnpm itself pinned.
# Override both with --build-arg IFRAMELY_COMMIT=<sha> if needed.
ARG IFRAMELY_COMMIT=51197717bc19509f2d5ada67801cc15b645ea214
ARG PNPM_VERSION=11.29.0

RUN apk add --no-cache --virtual .build git g++ make python3 && \
    git init -q . && \
    git fetch -q --depth 1 https://github.com/itteco/iframely.git ${IFRAMELY_COMMIT} && \
    git checkout -q FETCH_HEAD && \
    test "$(git rev-parse HEAD)" = "${IFRAMELY_COMMIT}" && \
    rm -rf .git && \
    corepack enable && \
    corepack prepare pnpm@${PNPM_VERSION} --activate && \
    pnpm install --frozen-lockfile --prod && \
    apk del .build

# Local config is copied after the install so it does not get clobbered.
COPY config.local.js /app/config.local.js

# Cloud Run injects PORT at runtime; iframely reads the PORT env var since v1.6.
# Default to 8061 for local docker-run smoke tests.
ENV PORT=8061
EXPOSE $PORT

# Run as the non-root node user (present in the node:22-alpine base image).
USER node

CMD ["node", "server.js"]
