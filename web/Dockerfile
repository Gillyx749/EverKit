# The parts are gathered once, on the machine that builds, so the same steps serve every processor.
FROM --platform=$BUILDPLATFORM node:22-alpine AS parts
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev --omit=optional --ignore-scripts && mkdir /empty
COPY server ./server
COPY public ./public
COPY kit ./kit
RUN chmod -R a+rX /app

FROM node:22-alpine
LABEL org.opencontainers.image.source="https://github.com/Gillyx749/EverKit" \
      org.opencontainers.image.title="EverKit Web" \
      org.opencontainers.image.description="Projects, notes, to-dos and knowledge in your browser" \
      org.opencontainers.image.licenses="GPL-3.0-only"
ENV NODE_ENV=production DATA_DIR=/data PORT=8080
WORKDIR /app
COPY --from=parts /app ./
COPY --from=parts /empty /data
VOLUME /data
EXPOSE 8080
HEALTHCHECK --interval=60s --timeout=5s --start-period=20s CMD wget -qO- http://127.0.0.1:8080/api/health || exit 1
CMD ["node", "server/server.mjs"]
