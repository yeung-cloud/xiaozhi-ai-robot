FROM node:24-alpine AS build
ARG CLIENT
WORKDIR /build/platform/${CLIENT}
COPY platform/${CLIENT}/package*.json ./
RUN npm ci --no-audit --no-fund
COPY web/editor/face-assets.* /build/web/editor/
COPY platform/shared /build/platform/shared
COPY platform/${CLIENT}/ ./
RUN npm run build

FROM nginx:alpine
ARG CLIENT
ARG REALM
ENV API_REALM=${REALM} API_HOST=admin-api WEB_PORT=80
COPY --from=build /build/platform/${CLIENT}/dist/ /usr/share/nginx/html/
COPY platform/deploy/web.conf.template /etc/nginx/templates/default.conf.template
