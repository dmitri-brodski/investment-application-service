FROM node:24.24.0-alpine AS build
WORKDIR /portal
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginx:1.30.0-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /portal/dist/investment-portal/browser/ /usr/share/nginx/html/
