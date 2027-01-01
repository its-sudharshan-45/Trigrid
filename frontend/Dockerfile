# Trigrid frontend — multi-stage production image (Phase 12).
# Build:  docker build -t trigrid-frontend:1.0.0 --build-arg VITE_API_BASE_URL=https://api.example.com/api frontend/
# VITE_* values are build-time and must never contain secrets (public bundle).

FROM node:22-alpine AS build
WORKDIR /build
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
ARG VITE_API_BASE_URL=/api
ENV VITE_API_BASE_URL=${VITE_API_BASE_URL}
RUN npm run build

FROM nginx:1.27-alpine AS runtime
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/dist /usr/share/nginx/html
# nginx:alpine runs the master as root but workers as the unprivileged
# nginx user by default; no writes to the docroot are required.
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --retries=5 \
    CMD wget -qO- http://127.0.0.1:8080/healthz >/dev/null 2>&1 || exit 1
