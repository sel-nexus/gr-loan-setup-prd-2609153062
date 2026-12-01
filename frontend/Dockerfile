FROM node:16.20.2-alpine AS build
WORKDIR /build
COPY package.json package-lock.json ./
RUN npm ci --no-bin-links --ignore-scripts
COPY . .
RUN node node_modules/@angular/cli/bin/ng.js build --configuration production
FROM nginx:1.27.4-alpine
ENV API_UPSTREAM=http://backend:8080
COPY --from=build /build/dist/portal/ /usr/share/nginx/html/
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
EXPOSE 80
