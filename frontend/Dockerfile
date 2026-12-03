# ==============================================================================
# SEMHub Frontend - Production Multi-stage Dockerfile
# Node 22 / Vite + React + TypeScript -> Nginx Alpine
# ==============================================================================

# Stage 1: Build Vite static assets
FROM node:22-alpine AS builder
WORKDIR /app

# Install locked dependencies
COPY package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund

# Build production bundle
COPY . .
RUN npm run build

# Stage 2: Production Nginx Server
FROM nginx:1.27-alpine AS runner
WORKDIR /usr/share/nginx/html

# Clean default Nginx assets
RUN rm -rf ./*

# Copy built assets and custom nginx configuration
COPY --from=builder /app/dist .
COPY nginx.conf /etc/nginx/conf.d/default.conf

EXPOSE 80

HEALTHCHECK --interval=15s --timeout=5s --start-period=5s --retries=3 \
  CMD wget -q --spider http://127.0.0.1/ || exit 1

CMD ["nginx", "-g", "daemon off;"]
