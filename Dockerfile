FROM node:16.20.2-alpine AS frontend
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-bin-links --ignore-scripts
COPY frontend/ ./
RUN node node_modules/@angular/cli/bin/ng.js build --configuration production
FROM maven:3.9.9-eclipse-temurin-21 AS backend
WORKDIR /build/backend
COPY backend/pom.xml ./
COPY backend/src/ src/
COPY --from=frontend /build/frontend/dist/portal/ src/main/resources/static/
RUN mvn -B -DskipTests package
FROM azul/zulu-openjdk-alpine:21
WORKDIR /app
ENV TZ=UTC SERVER_PORT=8080
COPY --from=backend /build/backend/target/gr-loan-portal-1.0.0.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java","-jar","/app/app.jar"]
