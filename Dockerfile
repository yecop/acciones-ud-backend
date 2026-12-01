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
# Perfil prod por defecto: sin SPRING_PROFILES_ACTIVE la app no debe caer en dev (usuario demo y
# secreto JWT de desarrollo). Se puede sobrescribir al desplegar con -e SPRING_PROFILES_ACTIVE=...
ENV SPRING_PROFILES_ACTIVE=prod
# Sin privilegios de root dentro del contenedor.
RUN useradd --system --uid 10001 --no-create-home app
COPY --from=build --chown=app:app /app/target/*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java","-jar","/app/app.jar"]
