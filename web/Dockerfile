# 构建上下文必须为仓库根目录：docker build -f web/Dockerfile .
# 多阶段：Node 构建前端产物 → Caddy 托管静态并反代 API/WS
FROM node:22-alpine AS build

WORKDIR /src
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

FROM caddy:2-alpine

COPY deploy/Caddyfile /etc/caddy/Caddyfile
COPY --from=build /src/dist /srv/www

EXPOSE 80 443
