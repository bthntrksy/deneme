
# ==============================
# Stage 1: Build
# ==============================
FROM maven:3.9-eclipse-temurin-17 AS build

WORKDIR /app

# Maven Wrapper ve bağımlılıklar
COPY .mvn .mvn
COPY mvnw pom.xml ./

RUN sed -i 's/\r$//' mvnw && chmod +x mvnw

RUN ./mvnw -B dependency:go-offline

# Kaynak kodlar
COPY src ./src

# JAR oluştur
RUN ./mvnw -B clean package -DskipTests

# ==============================
# Stage 2: Runtime
# ==============================
FROM eclipse-temurin:17-jre

WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
