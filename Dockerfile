# syntax=docker/dockerfile:1

# ---- build ----
# La imagen base ya incluye Maven 3.9 + JDK 17; usamos 'mvn' directamente
# (el wrapper ./mvnw falla al resolver argumentos en este entorno Linux).
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
# Primero el POM para cachear la descarga de dependencias entre builds.
COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline
# Luego el código fuente y el empaquetado (sin pruebas en la imagen).
COPY src ./src
RUN mvn -B -ntp clean package -DskipTests

# ---- runtime ----
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java","-jar","/app/app.jar"]
