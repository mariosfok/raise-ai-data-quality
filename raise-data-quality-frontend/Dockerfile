# ==================================================
# Stage 1: Build the React production bundle (dist/)
# ==================================================
FROM node:22-alpine AS builder

WORKDIR /app

# Copy package manifests first to cache npm dependencies
COPY package.json package-lock.json ./
RUN npm ci

# Copy source code and compile static assets into /app/dist
COPY . .
RUN npm run build

# ==================================================
# Stage 2: Serve static files + proxy /api with Nginx
# ==================================================
FROM nginx:alpine

# Replace default Nginx config with our SPA + /api reverse-proxy config
COPY nginx.conf /etc/nginx/conf.d/default.conf

# Copy only the compiled static bundle from Stage 1
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 80
